import { useEffect, useMemo, useState } from "react";

// "Telefon yedeği": what the Android app pushed to /api/personal-backup.
// Records are decrypted server-side for the signed-in user only.
// 0.16.3: tarihe göre sıralama, tür / tarih aralığı / metin filtresi ve
// tüm türleri tek zaman çizelgesinde gösteren "Tümü" görünümü.

type Request = <T>(path: string, init?: RequestInit) => Promise<T>;
type Kind = "contacts" | "sms" | "calls" | "app_usage";
type View = Kind | "all";
type KindStatus = { kind: Kind; count: number; lastSyncAt?: string };
type ListItem = { key: string; revision: number; updatedAt: string; data: Record<string, unknown> | null };
type ListPage = { kind: Kind; items: ListItem[]; nextAfter?: string; total: number };
type Row = ListItem & { kind: Kind; at: number };
type Range = "all" | "today" | "7d" | "30d" | "custom";
type Sort = "desc" | "asc";

const LABELS: Record<Kind, string> = {
  contacts: "Rehber",
  sms: "SMS",
  calls: "Arama kayıtları",
  app_usage: "Uygulama kullanımı"
};
const ORDER: Kind[] = ["contacts", "sms", "calls", "app_usage"];
const PAGE = 500;
// Safety cap per kind (500 × 40 = 20.000 kayıt); phone backups are far smaller.
const MAX_PAGES = 40;
const DAY = 24 * 60 * 60 * 1000;

function str(v: unknown): string {
  return typeof v === "string" ? v : typeof v === "number" ? String(v) : "";
}
function num(v: unknown): number {
  return typeof v === "number" && Number.isFinite(v) ? v : 0;
}
function when(ms: number): string {
  return ms > 0 ? new Date(ms).toLocaleString("tr-TR", { dateStyle: "medium", timeStyle: "short" }) : "—";
}
function duration(sec: number): string {
  if (sec <= 0) return "0 sn";
  const m = Math.floor(sec / 60);
  const s = sec % 60;
  if (m >= 60) return `${Math.floor(m / 60)} sa ${m % 60} dk`;
  return m > 0 ? `${m} dk ${s} sn` : `${s} sn`;
}
const CALL_TYPES: Record<string, string> = {
  incoming: "Gelen", outgoing: "Giden", missed: "Cevapsız", rejected: "Reddedilen",
  blocked: "Engellenen", voicemail: "Sesli mesaj", answered_externally: "Başka cihazda"
};
const SMS_TYPES: Record<string, string> = {
  inbox: "Gelen", sent: "Giden", draft: "Taslak", outbox: "Giden kutusu", failed: "Gönderilemedi", queued: "Sırada"
};

function backedUpAt(item: ListItem): number {
  const t = Date.parse(item.updatedAt || "");
  return Number.isFinite(t) ? t : 0;
}

/** Event time of a record; contacts have none, so their backup time is used. */
function eventAt(kind: Kind, item: ListItem): number {
  const d = item.data || {};
  if (kind === "sms" || kind === "calls") return num(d.dateMs) || backedUpAt(item);
  if (kind === "app_usage") {
    if (num(d.lastUsedMs)) return num(d.lastUsedMs);
    const day = Date.parse(str(d.day));
    return Number.isFinite(day) ? day : backedUpAt(item);
  }
  return backedUpAt(item);
}

function startOfToday(): number {
  const d = new Date();
  d.setHours(0, 0, 0, 0);
  return d.getTime();
}
function parseDay(v: string, endOfDay: boolean): number | undefined {
  if (!v) return undefined;
  const [y, m, d] = v.split("-").map(Number);
  if (!y || !m || !d) return undefined;
  const t = endOfDay ? new Date(y, m - 1, d, 23, 59, 59, 999) : new Date(y, m - 1, d, 0, 0, 0, 0);
  return t.getTime();
}

export function PhoneBackupPanel({ request }: { request: Request }) {
  const [status, setStatus] = useState<KindStatus[]>([]);
  const [view, setView] = useState<View>("all");
  const [data, setData] = useState<Partial<Record<Kind, ListItem[]>>>({});
  const [truncated, setTruncated] = useState<Partial<Record<Kind, boolean>>>({});
  const [query, setQuery] = useState("");
  const [range, setRange] = useState<Range>("all");
  const [from, setFrom] = useState("");
  const [to, setTo] = useState("");
  const [sort, setSort] = useState<Sort>("desc");
  const [loading, setLoading] = useState(false);
  const [note, setNote] = useState("");
  const [shown, setShown] = useState(PAGE);

  useEffect(() => {
    request<{ kinds: KindStatus[] }>("/api/personal-backup/status")
      .then((s) => setStatus(s.kinds || []))
      .catch((e) => setNote(e instanceof Error ? e.message : "Durum alınamadı"));
  }, []);

  async function loadKind(target: Kind): Promise<void> {
    let after: string | undefined;
    const all: ListItem[] = [];
    let pages = 0;
    do {
      const qs = new URLSearchParams({ limit: String(PAGE) });
      if (after) qs.set("after", after);
      const page = await request<ListPage>(`/api/personal-backup/${target}?${qs.toString()}`);
      all.push(...(page.items || []));
      after = page.nextAfter || undefined;
      pages++;
    } while (after && pages < MAX_PAGES);
    setData((prev) => ({ ...prev, [target]: all }));
    setTruncated((prev) => ({ ...prev, [target]: Boolean(after) }));
  }

  async function ensureLoaded(kinds: Kind[], force = false) {
    const missing = force ? kinds : kinds.filter((k) => !data[k]);
    if (missing.length === 0) return;
    setLoading(true);
    setNote("");
    try {
      await Promise.all(missing.map((k) => loadKind(k)));
    } catch (e) {
      setNote(e instanceof Error ? e.message : "Liste alınamadı");
    } finally {
      setLoading(false);
    }
  }

  useEffect(() => {
    setShown(PAGE);
    void ensureLoaded(view === "all" ? ORDER : [view]);
  }, [view]);

  const bounds = useMemo((): { min?: number; max?: number } => {
    const now = Date.now();
    switch (range) {
      case "today": return { min: startOfToday() };
      case "7d": return { min: now - 7 * DAY };
      case "30d": return { min: now - 30 * DAY };
      case "custom": return { min: parseDay(from, false), max: parseDay(to, true) };
      default: return {};
    }
  }, [range, from, to]);

  const visible = useMemo(() => {
    const kinds = view === "all" ? ORDER : [view];
    const q = query.trim().toLocaleLowerCase("tr-TR");
    const rows: Row[] = [];
    for (const k of kinds) {
      for (const it of data[k] || []) {
        const at = eventAt(k, it);
        if (bounds.min !== undefined && at < bounds.min) continue;
        if (bounds.max !== undefined && at > bounds.max) continue;
        if (q && !JSON.stringify(it.data || {}).toLocaleLowerCase("tr-TR").includes(q)) continue;
        rows.push({ ...it, kind: k, at });
      }
    }
    rows.sort((a, b) => (sort === "desc" ? b.at - a.at : a.at - b.at));
    return rows;
  }, [data, view, query, bounds, sort]);

  useEffect(() => { setShown(PAGE); }, [query, range, from, to, sort]);

  const byKind = new Map(status.map((s) => [s.kind, s]));
  const anyTruncated = (view === "all" ? ORDER : [view]).some((k) => truncated[k]);
  const filtersActive = query.trim() !== "" || range !== "all";

  function refresh() {
    request<{ kinds: KindStatus[] }>("/api/personal-backup/status")
      .then((s) => setStatus(s.kinds || []))
      .catch(() => undefined);
    void ensureLoaded(view === "all" ? ORDER : [view], true);
  }

  function clearFilters() {
    setQuery("");
    setRange("all");
    setFrom("");
    setTo("");
    setSort("desc");
  }

  return (
    <div className="collab-panel">
      <h2>Telefon yedeği</h2>
      <p style={{ color: "var(--muted)" }}>Android uygulamasının bu hesaba yedeklediği rehber, SMS, arama kayıtları ve uygulama kullanımı. Bu küçük veriler telefonda değişiklik olur olmaz Wi‑Fi veya mobil veriyle sessizce yedeklenir. Kayıtlar sunucuda şifreli saklanır, yalnızca siz görürsünüz.</p>
      <div className="stats-grid">
        <article onClick={() => setView("all")} style={{ cursor: "pointer", outline: view === "all" ? "2px solid #2f6fed" : undefined }}>
          <span>Tümü</span>
          <strong>{status.reduce((n, s) => n + (s.count || 0), 0)}</strong>
          <small>Tüm türler tarih sırasıyla</small>
        </article>
        {ORDER.map((k) => {
          const s = byKind.get(k);
          return (
            <article key={k} onClick={() => setView(k)} style={{ cursor: "pointer", outline: view === k ? "2px solid #2f6fed" : undefined }}>
              <span>{LABELS[k]}</span>
              <strong>{s ? s.count : 0}</strong>
              <small>{s?.lastSyncAt ? "Son yedek: " + new Date(s.lastSyncAt).toLocaleString("tr-TR") : "Henüz yedek yok"}</small>
            </article>
          );
        })}
      </div>

      <div className="collab-panel-header" style={{ flexWrap: "wrap", gap: 8 }}>
        <h3>{view === "all" ? "Tüm kayıtlar" : LABELS[view]}</h3>
        <button type="button" disabled={loading} onClick={refresh}>Yenile</button>
      </div>
      <div style={{ display: "flex", flexWrap: "wrap", gap: 8, alignItems: "center", marginBottom: 12 }}>
        <label>
          Tür{" "}
          <select value={view} onChange={(e) => setView(e.target.value as View)}>
            <option value="all">Tümü</option>
            {ORDER.map((k) => <option key={k} value={k}>{LABELS[k]}</option>)}
          </select>
        </label>
        <label>
          Tarih{" "}
          <select value={range} onChange={(e) => setRange(e.target.value as Range)}>
            <option value="all">Tüm zamanlar</option>
            <option value="today">Bugün</option>
            <option value="7d">Son 7 gün</option>
            <option value="30d">Son 30 gün</option>
            <option value="custom">Tarih aralığı…</option>
          </select>
        </label>
        {range === "custom" && (
          <>
            <label>Başlangıç <input type="date" value={from} max={to || undefined} onChange={(e) => setFrom(e.target.value)} /></label>
            <label>Bitiş <input type="date" value={to} min={from || undefined} onChange={(e) => setTo(e.target.value)} /></label>
          </>
        )}
        <label>
          Sıralama{" "}
          <select value={sort} onChange={(e) => setSort(e.target.value as Sort)}>
            <option value="desc">En yeni → en eski</option>
            <option value="asc">En eski → en yeni</option>
          </select>
        </label>
        <input className="search-input" value={query} onChange={(e) => setQuery(e.target.value)} placeholder="Ara: numara, isim, mesaj, uygulama…" />
        {filtersActive && <button type="button" onClick={clearFilters}>Filtreleri temizle</button>}
      </div>

      {note && <div className="notice">{note}</div>}
      {anyTruncated && <div className="notice">Çok fazla kayıt var; en fazla {PAGE * MAX_PAGES} kayıt/tür listelendi.</div>}
      {(view === "app_usage" || view === "all") && (
        <p style={{ color: "var(--muted)" }}>Uygulama kullanımı: her satır bir uygulamanın bir günlük kullanımıdır (açılış sayısı ve ön planda kalma süresi). İçerik okunmaz. Rehber kayıtlarında tarih, kaydın yedeklendiği zamandır.</p>
      )}
      <p style={{ color: "var(--muted)" }}>{visible.length} kayıt{filtersActive ? " (filtreli)" : ""}</p>
      <ul className="plain-list">
        {visible.slice(0, shown).map((it) => (
          <li key={it.kind + ":" + it.key}>
            <small style={{ color: "var(--muted)" }}>{when(it.at)}{view === "all" ? " · " + LABELS[it.kind] : ""}</small>
            <div>{renderRow(it.kind, it)}</div>
          </li>
        ))}
      </ul>
      {!loading && visible.length === 0 && (
        <p style={{ color: "var(--muted)" }}>{filtersActive ? "Bu filtrelere uyan kayıt yok." : "Kayıt yok. Telefonda TR Driver → Yedek ayarlarından ilgili anahtarı açın."}</p>
      )}
      {visible.length > shown && <button type="button" onClick={() => setShown((n) => n + PAGE)}>Daha fazla göster ({visible.length - shown})</button>}
      {loading && <p style={{ color: "var(--muted)" }}>Yükleniyor…</p>}
    </div>
  );
}

function renderRow(kind: Kind, it: ListItem) {
  const d = it.data || {};
  if (kind === "contacts") {
    const phones = Array.isArray(d.phones) ? (d.phones as Record<string, unknown>[]).map((p) => str(p.value)).filter(Boolean) : [];
    const emails = Array.isArray(d.emails) ? (d.emails as Record<string, unknown>[]).map((p) => str(p.value)).filter(Boolean) : [];
    return <><strong>{str(d.displayName) || "(adsız)"}</strong> — {[...phones, ...emails].join(", ")}</>;
  }
  if (kind === "sms") {
    return <><strong>{str(d.address)}</strong> <small>· {SMS_TYPES[str(d.type)] || str(d.type)}</small><div>{str(d.body)}</div></>;
  }
  if (kind === "calls") {
    const who = str(d.name) ? `${str(d.name)} (${str(d.number)})` : str(d.number) || "Gizli numara";
    return <><strong>{who}</strong> <small>· {CALL_TYPES[str(d.type)] || str(d.type)} · {duration(num(d.durationSec))}</small></>;
  }
  return (
    <><strong>{str(d.label) || str(d.packageName)}</strong> <small>· {str(d.day)} · {num(d.opens)} kez açıldı · {duration(Math.round(num(d.foregroundMs) / 1000))}</small></>
  );
}
