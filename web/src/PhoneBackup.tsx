import { useEffect, useMemo, useState } from "react";

// "Telefon yedeği": what the Android app pushed to /api/personal-backup.
// Records are decrypted server-side for the signed-in user only.

type Request = <T>(path: string, init?: RequestInit) => Promise<T>;
type Kind = "contacts" | "sms" | "calls" | "app_usage";
type KindStatus = { kind: Kind; count: number; lastSyncAt?: string };
type ListItem = { key: string; revision: number; updatedAt: string; data: Record<string, unknown> | null };
type ListPage = { kind: Kind; items: ListItem[]; nextAfter?: string; total: number };

const LABELS: Record<Kind, string> = {
  contacts: "Rehber",
  sms: "SMS",
  calls: "Arama kayıtları",
  app_usage: "Uygulama kullanımı"
};
const ORDER: Kind[] = ["contacts", "sms", "calls", "app_usage"];
const PAGE = 300;

function str(v: unknown): string {
  return typeof v === "string" ? v : typeof v === "number" ? String(v) : "";
}
function num(v: unknown): number {
  return typeof v === "number" && Number.isFinite(v) ? v : 0;
}
function when(ms: number): string {
  return ms > 0 ? new Date(ms).toLocaleString("tr-TR") : "—";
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

function sortKey(kind: Kind, item: ListItem): number {
  const d = item.data || {};
  if (kind === "sms" || kind === "calls") return num(d.dateMs);
  if (kind === "app_usage") return num(d.lastUsedMs);
  return 0;
}

export function PhoneBackupPanel({ request }: { request: Request }) {
  const [status, setStatus] = useState<KindStatus[]>([]);
  const [kind, setKind] = useState<Kind>("contacts");
  const [items, setItems] = useState<ListItem[]>([]);
  const [next, setNext] = useState<string | undefined>();
  const [query, setQuery] = useState("");
  const [loading, setLoading] = useState(false);
  const [note, setNote] = useState("");

  useEffect(() => {
    request<{ kinds: KindStatus[] }>("/api/personal-backup/status")
      .then((s) => setStatus(s.kinds || []))
      .catch((e) => setNote(e instanceof Error ? e.message : "Durum alınamadı"));
  }, []);

  async function load(target: Kind, after?: string) {
    setLoading(true);
    setNote("");
    try {
      const qs = new URLSearchParams({ limit: String(PAGE) });
      if (after) qs.set("after", after);
      const page = await request<ListPage>(`/api/personal-backup/${target}?${qs.toString()}`);
      setItems((prev) => (after ? [...prev, ...page.items] : page.items));
      setNext(page.nextAfter || undefined);
    } catch (e) {
      setNote(e instanceof Error ? e.message : "Liste alınamadı");
    } finally {
      setLoading(false);
    }
  }

  useEffect(() => { setItems([]); setNext(undefined); void load(kind); }, [kind]);

  const visible = useMemo(() => {
    const q = query.trim().toLocaleLowerCase("tr-TR");
    const rows = q
      ? items.filter((it) => JSON.stringify(it.data || {}).toLocaleLowerCase("tr-TR").includes(q))
      : items.slice();
    if (kind === "contacts") {
      rows.sort((a, b) => str(a.data?.displayName).localeCompare(str(b.data?.displayName), "tr"));
    } else {
      rows.sort((a, b) => sortKey(kind, b) - sortKey(kind, a));
    }
    return rows;
  }, [items, query, kind]);

  const byKind = new Map(status.map((s) => [s.kind, s]));

  return (
    <div className="collab-panel">
      <h2>Telefon yedeği</h2>
      <p style={{ color: "var(--muted)" }}>Android uygulamasının bu hesaba yedeklediği rehber, SMS, arama kayıtları ve günlük uygulama kullanımı. Kayıtlar sunucuda şifreli saklanır, yalnızca siz görürsünüz.</p>
      <div className="stats-grid">
        {ORDER.map((k) => {
          const s = byKind.get(k);
          return (
            <article key={k} onClick={() => setKind(k)} style={{ cursor: "pointer", outline: kind === k ? "2px solid #2f6fed" : undefined }}>
              <span>{LABELS[k]}</span>
              <strong>{s ? s.count : 0}</strong>
              <small>{s?.lastSyncAt ? "Son: " + new Date(s.lastSyncAt).toLocaleString("tr-TR") : "Henüz yedek yok"}</small>
            </article>
          );
        })}
      </div>
      <div className="collab-panel-header">
        <h3>{LABELS[kind]}</h3>
        <input className="search-input" value={query} onChange={(e) => setQuery(e.target.value)} placeholder="Ara…" />
      </div>
      {note && <div className="notice">{note}</div>}
      {kind === "app_usage" && (
        <p style={{ color: "var(--muted)" }}>Her satır bir uygulamanın bir günlük kullanımıdır (açılış sayısı ve ön planda kalma süresi). Yalnızca açılan uygulamalar listelenir; içerik okunmaz.</p>
      )}
      <ul className="plain-list">
        {visible.map((it) => <li key={it.key}>{renderRow(kind, it)}</li>)}
      </ul>
      {!loading && visible.length === 0 && <p style={{ color: "var(--muted)" }}>Kayıt yok. Telefonda TR Driver → Yedek ayarlarından ilgili anahtarı açın.</p>}
      {next && <button disabled={loading} onClick={() => void load(kind, next)}>Daha fazla yükle</button>}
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
    return <><strong>{str(d.address)}</strong> <small>· {SMS_TYPES[str(d.type)] || str(d.type)} · {when(num(d.dateMs))}</small><div>{str(d.body)}</div></>;
  }
  if (kind === "calls") {
    const who = str(d.name) ? `${str(d.name)} (${str(d.number)})` : str(d.number) || "Gizli numara";
    return <><strong>{who}</strong> <small>· {CALL_TYPES[str(d.type)] || str(d.type)} · {when(num(d.dateMs))} · {duration(num(d.durationSec))}</small></>;
  }
  return (
    <><strong>{str(d.label) || str(d.packageName)}</strong> <small>· {str(d.day)} · {num(d.opens)} kez açıldı · {duration(Math.round(num(d.foregroundMs) / 1000))} · son {when(num(d.lastUsedMs))}</small></>
  );
}
