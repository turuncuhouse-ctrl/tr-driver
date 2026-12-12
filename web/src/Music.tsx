import { useCallback, useEffect, useMemo, useRef, useState } from "react";

// Music player over the shared folder ("Ortak Paylaşım"). The server decides
// what each user may hear (/api/music/*); this file only plays it.

type Request = <T>(path: string, init?: RequestInit) => Promise<T>;

export type Track = {
  path: string;
  name: string;
  title: string;
  folder: string;
  size: number;
  ext: string;
  isFavorite: boolean;
  missing?: boolean;
};
type Folder = { path: string; name: string; trackCount: number };
type Library = { path: string; folders: Folder[]; tracks: Track[]; truncated: boolean };
type Playlist = { id: number; name: string; itemCount: number };
type PlaylistItem = { id: number; position: number; track: Track };
type PlaylistDetail = Playlist & { items: PlaylistItem[] };
type Repeat = "off" | "all" | "one";

const AUDIO_EXT = [".mp3", ".flac", ".m4a", ".aac", ".ogg", ".opus", ".wav"];

export function isAudioName(name: string) {
  const lower = name.toLowerCase();
  return AUDIO_EXT.some((ext) => lower.endsWith(ext));
}

export function trackFromPath(path: string, size = 0): Track {
  const name = path.split("/").pop() || path;
  const folder = path.includes("/") ? path.slice(0, path.lastIndexOf("/")) : "";
  const dot = name.lastIndexOf(".");
  return { path, name, title: dot > 0 ? name.slice(0, dot) : name, folder, size, ext: name.slice(dot + 1).toLowerCase(), isFavorite: false };
}

const streamURL = (path: string) => `/api/music/stream?path=${encodeURIComponent(path)}`;
const q = (params: Record<string, string>) => new URLSearchParams(params).toString();

function fmt(sec: number) {
  if (!Number.isFinite(sec) || sec < 0) return "0:00";
  const m = Math.floor(sec / 60);
  const s = Math.floor(sec % 60);
  return `${m}:${s.toString().padStart(2, "0")}`;
}

function shuffled<T>(items: T[]): T[] {
  const out = items.slice();
  for (let i = out.length - 1; i > 0; i--) {
    const j = Math.floor(Math.random() * (i + 1));
    [out[i], out[j]] = [out[j], out[i]];
  }
  return out;
}

export type MusicPlayer = ReturnType<typeof useMusicPlayer>;

/** Player state for the whole app: one audio element, a queue and controls. */
export function useMusicPlayer(request: Request) {
  const audioRef = useRef<HTMLAudioElement | null>(null);
  const [queue, setQueue] = useState<Track[]>([]);
  const [index, setIndex] = useState(-1);
  const [playing, setPlaying] = useState(false);
  const [position, setPosition] = useState(0);
  const [duration, setDuration] = useState(0);
  const [volume, setVolumeState] = useState(() => Number(localStorage.getItem("trd-music-volume") ?? "0.8"));
  const [shuffle, setShuffle] = useState(false);
  const [repeat, setRepeat] = useState<Repeat>("off");
  const [error, setError] = useState("");
  const [favVersion, setFavVersion] = useState(0);
  const state = useRef({ queue, index, repeat });
  state.current = { queue, index, repeat };

  if (!audioRef.current && typeof Audio !== "undefined") {
    audioRef.current = new Audio();
    audioRef.current.preload = "auto";
  }

  const current = index >= 0 && index < queue.length ? queue[index] : null;

  const load = useCallback((track: Track | null) => {
    const audio = audioRef.current;
    if (!audio || !track) return;
    setError("");
    audio.src = streamURL(track.path);
    void audio.play().catch(() => setPlaying(false));
  }, []);

  const playQueue = useCallback((tracks: Track[], start = 0, shuffleIt = false) => {
    const playable = tracks.filter((t) => !t.missing);
    if (!playable.length) return;
    let list = playable;
    let at = Math.max(0, Math.min(start, playable.length - 1));
    if (shuffleIt) {
      const first = playable[at];
      list = [first, ...shuffled(playable.filter((_, i) => i !== at))];
      at = 0;
      setShuffle(true);
    }
    setQueue(list);
    setIndex(at);
    load(list[at]);
  }, [load]);

  const enqueue = useCallback((track: Track) => {
    setQueue((prev) => {
      if (!prev.length) {
        setIndex(0);
        load(track);
        return [track];
      }
      return [...prev, track];
    });
  }, [load]);

  const go = useCallback((delta: number) => {
    const { queue: list, index: at, repeat: rep } = state.current;
    if (!list.length) return;
    const audio = audioRef.current;
    if (delta < 0 && audio && audio.currentTime > 3) {
      audio.currentTime = 0;
      return;
    }
    let next = at + delta;
    if (next >= list.length) {
      if (rep !== "all") {
        setPlaying(false);
        return;
      }
      next = 0;
    }
    if (next < 0) next = rep === "all" ? list.length - 1 : 0;
    setIndex(next);
    load(list[next]);
  }, [load]);

  useEffect(() => {
    const audio = audioRef.current;
    if (!audio) return;
    audio.volume = volume;
    const onTime = () => setPosition(audio.currentTime);
    const onMeta = () => setDuration(audio.duration || 0);
    const onPlay = () => setPlaying(true);
    const onPause = () => setPlaying(false);
    const onEnded = () => {
      if (state.current.repeat === "one") {
        audio.currentTime = 0;
        void audio.play();
        return;
      }
      go(1);
    };
    const onError = () => { setPlaying(false); setError("Parça çalınamadı"); };
    audio.addEventListener("timeupdate", onTime);
    audio.addEventListener("loadedmetadata", onMeta);
    audio.addEventListener("durationchange", onMeta);
    audio.addEventListener("play", onPlay);
    audio.addEventListener("pause", onPause);
    audio.addEventListener("ended", onEnded);
    audio.addEventListener("error", onError);
    return () => {
      audio.removeEventListener("timeupdate", onTime);
      audio.removeEventListener("loadedmetadata", onMeta);
      audio.removeEventListener("durationchange", onMeta);
      audio.removeEventListener("play", onPlay);
      audio.removeEventListener("pause", onPause);
      audio.removeEventListener("ended", onEnded);
      audio.removeEventListener("error", onError);
    };
  }, [go, volume]);

  // Media keys and the browser's media notification.
  useEffect(() => {
    const ms = typeof navigator !== "undefined" ? navigator.mediaSession : undefined;
    if (!ms || !current) return;
    ms.metadata = new MediaMetadata({ title: current.title, artist: current.folder || "TR Driver", album: "TR Driver Müzik" });
    ms.setActionHandler("previoustrack", () => go(-1));
    ms.setActionHandler("nexttrack", () => go(1));
    ms.setActionHandler("play", () => void audioRef.current?.play());
    ms.setActionHandler("pause", () => audioRef.current?.pause());
  }, [current, go]);

  useEffect(() => () => { audioRef.current?.pause(); }, []);

  const toggle = useCallback(() => {
    const audio = audioRef.current;
    if (!audio || !current) return;
    if (audio.paused) void audio.play().catch(() => undefined);
    else audio.pause();
  }, [current]);

  const seek = useCallback((sec: number) => {
    const audio = audioRef.current;
    if (audio && Number.isFinite(sec)) audio.currentTime = sec;
  }, []);

  const setVolume = useCallback((v: number) => {
    setVolumeState(v);
    localStorage.setItem("trd-music-volume", String(v));
  }, []);

  const toggleShuffle = useCallback(() => {
    setShuffle((on) => {
      const { queue: list, index: at } = state.current;
      if (!on && list.length > 1 && at >= 0) {
        const first = list[at];
        setQueue([first, ...shuffled(list.filter((_, i) => i !== at))]);
        setIndex(0);
      }
      return !on;
    });
  }, []);

  const cycleRepeat = useCallback(() => setRepeat((r) => (r === "off" ? "all" : r === "all" ? "one" : "off")), []);

  const setFavorite = useCallback(async (track: Track, like: boolean) => {
    if (like) await request("/api/music/favorites", { method: "PUT", body: JSON.stringify({ path: track.path }) });
    else await request(`/api/music/favorites?${q({ path: track.path })}`, { method: "DELETE" });
    setQueue((prev) => prev.map((t) => (t.path === track.path ? { ...t, isFavorite: like } : t)));
    setFavVersion((v) => v + 1);
  }, [request]);

  return {
    queue, index, current, playing, position, duration, volume, shuffle, repeat, error, favVersion,
    playQueue, enqueue, toggle, next: () => go(1), prev: () => go(-1), seek, setVolume, toggleShuffle, cycleRepeat, setFavorite,
  };
}

export function MiniPlayer({ player, onOpen }: { player: MusicPlayer; onOpen?: () => void }) {
  const t = player.current;
  if (!t) return null;
  return (
    <div className="music-mini" role="region" aria-label="Müzik çalar">
      <button type="button" className="music-mini-info" onClick={onOpen} title="Müzik">
        <strong>{t.title}</strong>
        <small>{player.error || t.folder || "Ortak Paylaşım"}</small>
      </button>
      <button type="button" className={`music-heart ${t.isFavorite ? "on" : ""}`} title={t.isFavorite ? "Beğeniyi kaldır" : "Beğen"}
        onClick={() => void player.setFavorite(t, !t.isFavorite).catch(() => undefined)}>{t.isFavorite ? "♥" : "♡"}</button>
      <div className="music-mini-controls">
        <div className="music-buttons">
          <button type="button" className={player.shuffle ? "on" : ""} onClick={player.toggleShuffle} title="Karışık">🔀</button>
          <button type="button" onClick={player.prev} title="Önceki">⏮</button>
          <button type="button" className="music-play" onClick={player.toggle} title={player.playing ? "Duraklat" : "Oynat"}>{player.playing ? "⏸" : "▶"}</button>
          <button type="button" onClick={player.next} title="Sonraki">⏭</button>
          <button type="button" className={player.repeat !== "off" ? "on" : ""} onClick={player.cycleRepeat}
            title={player.repeat === "one" ? "Tekrar: tek parça" : player.repeat === "all" ? "Tekrar: tümü" : "Tekrar kapalı"}>{player.repeat === "one" ? "🔂" : "🔁"}</button>
        </div>
        <div className="music-progress">
          <span>{fmt(player.position)}</span>
          <input type="range" min={0} max={player.duration || 0} step={1} value={Math.min(player.position, player.duration || 0)}
            onChange={(e) => player.seek(Number(e.target.value))} aria-label="İlerleme" />
          <span>{fmt(player.duration)}</span>
        </div>
      </div>
      <input className="music-volume" type="range" min={0} max={1} step={0.05} value={player.volume}
        onChange={(e) => player.setVolume(Number(e.target.value))} aria-label="Ses seviyesi" title="Ses seviyesi" />
    </div>
  );
}

type Tab = "folders" | "all" | "favorites" | "playlists";

export function MusicPanel({ request, player }: { request: Request; player: MusicPlayer }) {
  const [tab, setTab] = useState<Tab>("folders");
  const [path, setPath] = useState("");
  const [search, setSearch] = useState("");
  const [lib, setLib] = useState<Library | null>(null);
  const [favorites, setFavorites] = useState<Track[]>([]);
  const [playlists, setPlaylists] = useState<Playlist[]>([]);
  const [openList, setOpenList] = useState<PlaylistDetail | null>(null);
  const [addTarget, setAddTarget] = useState<Track[] | null>(null);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState("");
  const [note, setNote] = useState("");

  const run = useCallback(async (fn: () => Promise<void>) => {
    setLoading(true);
    setError("");
    try { await fn(); } catch (e) { setError(e instanceof Error ? e.message : "İşlem başarısız"); } finally { setLoading(false); }
  }, []);

  const loadLibrary = useCallback(() => run(async () => {
    const params: Record<string, string> = { path: tab === "all" ? "" : path };
    if (tab === "all") params.recursive = "1";
    if (search.trim()) params.q = search.trim();
    setLib(await request<Library>(`/api/music/library?${q(params)}`));
  }), [request, run, tab, path, search]);

  const loadFavorites = useCallback(() => run(async () => {
    setFavorites((await request<Track[] | null>("/api/music/favorites")) ?? []);
  }), [request, run]);

  const loadPlaylists = useCallback(() => run(async () => {
    setPlaylists((await request<Playlist[] | null>("/api/music/playlists")) ?? []);
  }), [request, run]);

  const openPlaylist = useCallback((id: number) => run(async () => {
    setOpenList(await request<PlaylistDetail>(`/api/music/playlists/${id}`));
  }), [request, run]);

  useEffect(() => {
    if (tab === "folders" || tab === "all") void loadLibrary();
    else if (tab === "favorites") void loadFavorites();
    else void loadPlaylists();
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [tab, path, player.favVersion]);

  const crumbs = useMemo(() => (path ? path.split("/") : []), [path]);

  async function like(track: Track) {
    await run(async () => {
      await player.setFavorite(track, !track.isFavorite);
      const flip = (t: Track) => (t.path === track.path ? { ...t, isFavorite: !track.isFavorite } : t);
      setLib((l) => (l ? { ...l, tracks: l.tracks.map(flip) } : l));
      setOpenList((p) => (p ? { ...p, items: p.items.map((it) => ({ ...it, track: flip(it.track) })) } : p));
    });
  }

  async function createPlaylist(): Promise<Playlist | null> {
    const name = window.prompt("Çalma listesi adı");
    if (!name?.trim()) return null;
    let created: Playlist | null = null;
    await run(async () => {
      created = await request<Playlist>("/api/music/playlists", { method: "POST", body: JSON.stringify({ name: name.trim() }) });
      setPlaylists((await request<Playlist[] | null>("/api/music/playlists")) ?? []);
    });
    return created;
  }

  async function addTo(list: Playlist, tracks: Track[]) {
    await run(async () => {
      const res = await request<{ added: number; skipped: number }>(`/api/music/playlists/${list.id}/items`, {
        method: "POST", body: JSON.stringify({ paths: tracks.map((t) => t.path) }),
      });
      setNote(`"${list.name}" listesine ${res.added} parça eklendi`);
      setAddTarget(null);
      if (openList?.id === list.id) await openPlaylist(list.id);
    });
  }

  async function chooseList(tracks: Track[]) {
    setPlaylists((await request<Playlist[] | null>("/api/music/playlists").catch(() => null)) ?? playlists);
    setAddTarget(tracks);
  }

  function rows(tracks: Track[], opts: { onRemove?: (index: number) => void } = {}) {
    if (!tracks.length) return <p className="music-empty">Burada henüz şarkı yok.</p>;
    return (
      <ul className="music-list">
        {tracks.map((t, i) => (
          <li key={`${t.path}-${i}`} className={`${player.current?.path === t.path ? "current" : ""} ${t.missing ? "missing" : ""}`}>
            <button type="button" className="music-row-play" disabled={t.missing} onClick={() => player.playQueue(tracks, i)} title="Çal">
              {player.current?.path === t.path && player.playing ? "♪" : "▶"}
            </button>
            <span className="music-row-title">
              <strong>{t.title}</strong>
              <small>{t.missing ? "Dosya taşınmış veya silinmiş" : t.folder || "/"}</small>
            </span>
            <button type="button" className={`music-heart ${t.isFavorite ? "on" : ""}`} onClick={() => void like(t)} title="Beğen">{t.isFavorite ? "♥" : "♡"}</button>
            <button type="button" disabled={t.missing} onClick={() => void chooseList([t])} title="Çalma listesine ekle">＋</button>
            <button type="button" disabled={t.missing} onClick={() => player.enqueue(t)} title="Sıraya ekle">⤓</button>
            {opts.onRemove && <button type="button" className="danger" onClick={() => opts.onRemove?.(i)} title="Listeden çıkar">✕</button>}
          </li>
        ))}
      </ul>
    );
  }

  const tracks = lib?.tracks ?? [];

  return (
    <section className="music-panel">
      <header className="music-header">
        <h2>Müzik</h2>
        <nav className="music-tabs">
          {([["folders", "Klasörler"], ["all", "Tüm Şarkılar"], ["favorites", "Beğendiklerim"], ["playlists", "Çalma Listelerim"]] as [Tab, string][]).map(([id, label]) => (
            <button key={id} type="button" className={tab === id ? "active" : ""} onClick={() => { setTab(id); setOpenList(null); setNote(""); }}>{label}</button>
          ))}
        </nav>
      </header>
      {error && <p className="music-error">{error}</p>}
      {note && <p className="music-note">{note}</p>}

      {(tab === "folders" || tab === "all") && (
        <>
          <form className="music-toolbar" onSubmit={(e) => { e.preventDefault(); void loadLibrary(); }}>
            <input value={search} onChange={(e) => setSearch(e.target.value)} placeholder="Şarkı veya klasör ara" />
            <button type="submit">Ara</button>
            <button type="button" disabled={!tracks.length} onClick={() => player.playQueue(tracks, 0)}>▶ Tümünü çal</button>
            <button type="button" disabled={!tracks.length} onClick={() => player.playQueue(tracks, Math.floor(Math.random() * tracks.length), true)}>🔀 Karışık çal</button>
            <button type="button" disabled={!tracks.length} onClick={() => void chooseList(tracks)}>＋ Listeye ekle</button>
          </form>
          {tab === "folders" && (
            <div className="music-crumbs">
              <button type="button" onClick={() => setPath("")}>Ortak Paylaşım</button>
              {crumbs.map((c, i) => (
                <button key={i} type="button" onClick={() => setPath(crumbs.slice(0, i + 1).join("/"))}>/ {c}</button>
              ))}
            </div>
          )}
          {loading && !lib ? <p>Yükleniyor…</p> : (
            <>
              {!!lib?.folders.length && (
                <div className="music-folders">
                  {lib.folders.map((f) => (
                    <button key={f.path} type="button" onClick={() => { setTab("folders"); setSearch(""); setPath(f.path); }}>
                      📁 {tab === "all" ? f.path : f.name}{f.trackCount ? ` · ${f.trackCount}` : ""}
                    </button>
                  ))}
                </div>
              )}
              {rows(tracks)}
              {lib?.truncated && <p className="music-note">Liste çok uzun; ilk sonuçlar gösteriliyor.</p>}
            </>
          )}
        </>
      )}

      {tab === "favorites" && (
        <>
          <div className="music-toolbar">
            <button type="button" disabled={!favorites.length} onClick={() => player.playQueue(favorites, 0)}>▶ Tümünü çal</button>
            <button type="button" disabled={!favorites.length} onClick={() => player.playQueue(favorites, 0, true)}>🔀 Karışık çal</button>
          </div>
          {rows(favorites)}
        </>
      )}

      {tab === "playlists" && !openList && (
        <>
          <div className="music-toolbar"><button type="button" onClick={() => void createPlaylist()}>＋ Yeni çalma listesi</button></div>
          {!playlists.length && <p className="music-empty">Henüz çalma listeniz yok.</p>}
          <ul className="music-list">
            {playlists.map((p) => (
              <li key={p.id}>
                <button type="button" className="music-row-title link" onClick={() => void openPlaylist(p.id)}>
                  <strong>{p.name}</strong><small>{p.itemCount} parça</small>
                </button>
              </li>
            ))}
          </ul>
        </>
      )}

      {tab === "playlists" && openList && (
        <>
          <div className="music-toolbar">
            <button type="button" onClick={() => { setOpenList(null); void loadPlaylists(); }}>← Listeler</button>
            <strong className="music-list-name">{openList.name}</strong>
            <button type="button" disabled={!openList.items.length} onClick={() => player.playQueue(openList.items.map((it) => it.track), 0)}>▶ Çal</button>
            <button type="button" disabled={!openList.items.length} onClick={() => player.playQueue(openList.items.map((it) => it.track), 0, true)}>🔀 Karışık</button>
            <button type="button" onClick={() => {
              const name = window.prompt("Yeni ad", openList.name);
              if (!name?.trim()) return;
              void run(async () => {
                await request(`/api/music/playlists/${openList.id}`, { method: "PATCH", body: JSON.stringify({ name: name.trim() }) });
                await openPlaylist(openList.id);
              });
            }}>Yeniden adlandır</button>
            <button type="button" className="danger" onClick={() => {
              if (!window.confirm(`"${openList.name}" silinsin mi?`)) return;
              void run(async () => {
                await request(`/api/music/playlists/${openList.id}`, { method: "DELETE" });
                setOpenList(null);
                setPlaylists((await request<Playlist[] | null>("/api/music/playlists")) ?? []);
              });
            }}>Sil</button>
          </div>
          {rows(openList.items.map((it) => it.track), {
            onRemove: (i) => {
              const item = openList.items[i];
              void run(async () => {
                await request(`/api/music/playlists/${openList.id}/items/${item.id}`, { method: "DELETE" });
                await openPlaylist(openList.id);
              });
            },
          })}
        </>
      )}

      {addTarget && (
        <div className="modal-backdrop" onClick={() => setAddTarget(null)}>
          <div className="modal music-modal" onClick={(e) => e.stopPropagation()}>
            <h3>Çalma listesine ekle ({addTarget.length} parça)</h3>
            <ul className="music-list">
              {playlists.map((p) => (
                <li key={p.id}><button type="button" className="music-row-title link" onClick={() => void addTo(p, addTarget)}><strong>{p.name}</strong><small>{p.itemCount} parça</small></button></li>
              ))}
            </ul>
            <div className="music-toolbar">
              <button type="button" onClick={async () => { const p = await createPlaylist(); if (p) await addTo(p, addTarget); }}>＋ Yeni liste</button>
              <button type="button" onClick={() => setAddTarget(null)}>Kapat</button>
            </div>
          </div>
        </div>
      )}
    </section>
  );
}
