// Souls matching, a line-for-line port of backend/souls/match.go so the
// Cloudflare deployment scores exactly like the Go reference (see
// test/parity.test.mjs, which checks both against the same cases).
// It compares two explicitly shared, aggregated listening profiles and knows
// nothing about Party sessions, accounts, listening dates or raw history.

export const MaxTracks = 100;
export const MaxArtists = 100;
export const MaxPlaylist = 50;

const encoder = new TextEncoder();

/** Byte-wise UTF-8 ordering, as Go's sort.Strings uses. */
export function cmp(a, b) {
  if (a === b) return 0;
  const x = encoder.encode(a);
  const y = encoder.encode(b);
  const n = Math.min(x.length, y.length);
  for (let i = 0; i < n; i++) if (x[i] !== y[i]) return x[i] - y[i];
  return x.length - y.length;
}

function normalized(s) {
  return String(s).trim().split(/\s+/u).filter(Boolean).join(" ").toLowerCase();
}

const trackKey = (t) => String(t.id ?? "").trim();
const artistKey = (a) => normalized(a.name ?? "");

function trackMap(p) {
  const m = new Map();
  for (const t of p.tracks ?? []) {
    const k = trackKey(t);
    if (k === "" || !(t.weight > 0)) continue;
    const old = m.get(k);
    if (!old || t.weight > old.weight) m.set(k, t);
  }
  return m;
}

function artistMap(p) {
  const m = new Map();
  for (const a of p.artists ?? []) {
    const k = artistKey(a);
    if (k === "" || !(a.weight > 0)) continue;
    const old = m.get(k);
    if (!old || a.weight > old.weight) m.set(k, a);
  }
  return m;
}

function weights(m) {
  const result = new Map();
  let total = 0;
  for (const v of m.values()) total += v.weight;
  if (total === 0) return result;
  for (const [k, v] of m) result.set(k, v.weight / total);
  return result;
}

const get = (m, k) => m.get(k) ?? 0;

function overlap(a, b) {
  let result = 0;
  for (const k of [...a.keys()].sort(cmp)) result += Math.min(a.get(k), get(b, k));
  return Math.min(1, result);
}

function commonKeys(a, b) {
  const keys = [...a.keys()].filter((k) => get(b, k) > 0);
  keys.sort((i, j) => {
    const x = Math.min(a.get(i), b.get(i));
    const y = Math.min(a.get(j), b.get(j));
    return x === y ? cmp(i, j) : y - x;
  });
  return keys;
}

function exclusiveKeys(a, b) {
  const keys = [...a.keys()].filter((k) => get(b, k) === 0);
  keys.sort((i, j) => (a.get(i) === a.get(j) ? cmp(i, j) : a.get(j) - a.get(i)));
  return keys;
}

const publicTrack = (t) => {
  const out = { id: t.id, title: t.title, artist: t.artist, weight: 0 };
  if (t.artwork) out.artwork = t.artwork;
  return out;
};
const publicArtist = (a) => {
  const out = { name: a.name, weight: 0 };
  if (a.artwork) out.artwork = a.artwork;
  return out;
};

/** What matches the two most: the best shared item, else the heaviest across both. */
function bestKey(a, b) {
  const common = commonKeys(a, b);
  if (common.length > 0) return common[0];
  const keys = [...new Set([...a.keys(), ...b.keys()])].sort(cmp);
  let best = "";
  let bestWeight = -1;
  for (const k of keys) {
    const w = get(a, k) + get(b, k);
    if (w > bestWeight) { best = k; bestWeight = w; }
  }
  return best;
}

/** Shared tracks from 10 (0%) to 40 (100%); the rest split evenly. */
export function playlistShares(percent) {
  const p = Math.max(0, Math.min(100, percent));
  const both = 10 + Math.round((p * 30) / 100);
  const rest = MaxPlaylist - both;
  const first = Math.floor(rest / 2);
  return [both, first, rest - first];
}

export class HistoryError extends Error {}

export function compare(first, second) {
  if ((first.tracks?.length ?? 0) > MaxTracks || (second.tracks?.length ?? 0) > MaxTracks ||
      (first.artists?.length ?? 0) > MaxArtists || (second.artists?.length ?? 0) > MaxArtists) {
    throw new HistoryError("profile exceeds limits");
  }
  const at = trackMap(first), bt = trackMap(second);
  const aa = artistMap(first), ba = artistMap(second);
  if (at.size === 0 || bt.size === 0) throw new HistoryError("both listeners need listening history");
  const x = weights(at), y = weights(bt);
  const u = weights(aa), v = weights(ba);
  let score = overlap(x, y);
  if (u.size > 0 && v.size > 0) score = 0.4 * score + 0.6 * overlap(u, v);
  const result = { percent: Math.round(100 * score), playlist: [] };

  const song = bestKey(x, y);
  if (song !== "") result.song = publicTrack(at.get(song) ?? bt.get(song));
  const artist = bestKey(u, v);
  if (artist !== "") result.artist = publicArtist(aa.get(artist) ?? ba.get(artist));

  const common = commonKeys(x, y), left = exclusiveKeys(x, y), right = exclusiveKeys(y, x);
  const [wantBoth, wantFirst, wantSecond] = playlistShares(result.percent);
  let nb = Math.min(wantBoth, common.length);
  let nf = Math.min(wantFirst, left.length);
  let ns = Math.min(wantSecond, right.length);
  for (let spare = MaxPlaylist - nb - nf - ns; spare > 0;) {
    let moved = false;
    if (nb < common.length && spare > 0) { nb++; spare--; moved = true; }
    if (nf < left.length && spare > 0) { nf++; spare--; moved = true; }
    if (ns < right.length && spare > 0) { ns++; spare--; moved = true; }
    if (!moved) break;
  }
  const groups = [
    { keys: common, n: nb, source: "both", from: at },
    { keys: left, n: nf, source: "first", from: at },
    { keys: right, n: ns, source: "second", from: bt },
  ];
  const used = [0, 0, 0];
  const total = nb + nf + ns;
  while (result.playlist.length < total) {
    let pick = -1, lag = 2;
    groups.forEach((g, i) => {
      if (used[i] >= g.n) return;
      const r = used[i] / g.n;
      if (r < lag) { pick = i; lag = r; }
    });
    if (pick < 0) break;
    const g = groups[pick];
    result.playlist.push({ ...publicTrack(g.from.get(g.keys[used[pick]])), source: g.source });
    used[pick]++;
  }
  return result;
}
