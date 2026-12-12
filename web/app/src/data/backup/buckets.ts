/**
 * Listening history in the Android app's own shape (`StoredBucket`, see
 * app/src/main/java/com/music/bitchord/data/stats/ListeningStats.kt and
 * BucketMath.kt), so the web and the phone read and write the same months.
 *
 * A month is an aggregate, not an event log: per track, artist and album,
 * milliseconds played and plays counted, plus per-hour and per-day totals.
 * One JSON file per calendar month (`YYYY-MM`), gzipped, in Google Drive's
 * appDataFolder as `replay-<deviceId>-<month>.json.gz`; a device's manifest
 * (`device-<deviceId>.json.gz`) lists its months with the SHA-256 of each
 * month's canonical bytes.
 *
 * ## Canonical bytes
 *
 * kotlinx.serialization with `encodeDefaults = true` writes every field,
 * always, in declaration order — including nulls and empty collections. The
 * canonical form here reproduces that exactly (same keys, same order, same
 * defaults), so a month the web uploads hashes the same as one the phone
 * would write, and the phone's sync planner recognises it. Field order is
 * load-bearing: do not reorder the keys in `canonicalBucket` /
 * `canonicalTrack` / `canonicalName`.
 *
 * Decoding is lenient (`ignoreUnknownKeys` on the phone): missing fields get
 * their defaults, unknown fields are dropped.
 */

/** Milliseconds of one track, artist or album on one day (`YYYY-MM-DD`). */
export interface DayStats {
  ms: number;
  plays: number;
}

/** One track's totals inside a month. */
export interface TrackEntry {
  id: string;
  title: string;
  artist: string;
  album: string | null;
  albumId: string | null;
  artistId: string | null;
  art: string | null;
  ms: number;
  plays: number;
  /** Epoch millis of the last listen. */
  last: number;
  /** Per-day breakdown. Key: `YYYY-MM-DD`. */
  days: Record<string, DayStats>;
  /** Measured listening with another connected Party member, by day. */
  partyDays: Record<string, number>;
  /** Measured listening from a Souls shared playlist, by day. */
  soulsDays: Record<string, number>;
}

/** One artist's or album's totals. */
export interface NameEntry {
  name: string;
  sub: string | null;
  art: string | null;
  id: string | null;
  ms: number;
  plays: number;
  /** Written for the reader's benefit; never read back (recomputed on load). */
  key: string | null;
  /** Per-day breakdown. Key: `YYYY-MM-DD`. */
  days: Record<string, DayStats>;
}

/** One calendar month of listening. */
export interface StoredBucket {
  version: number;
  /** `YYYY-MM`. */
  month: string;
  tracks: TrackEntry[];
  artists: NameEntry[];
  albums: NameEntry[];
  /** Milliseconds played per hour of the day, 0..23. */
  hours: number[];
  /** Milliseconds played per day of the month. Key: day of month. */
  days: Record<string, number>;
  /** Per-day sub-buckets for tracks. Key: `YYYY-MM-DD`. */
  trackDays: Record<string, DayStats> | null;
  /** Per-day sub-buckets for artists. Key: `YYYY-MM-DD`. */
  artistDays: Record<string, DayStats> | null;
  /** Per-day sub-buckets for albums. Key: `YYYY-MM-DD`. */
  albumDays: Record<string, DayStats> | null;
}

/** A device's manifest, written after its months (see ReplaySync.kt). */
export interface DeviceManifest {
  schema: number;
  deviceId: string;
  name: string;
  ownerInstall: string;
  updatedAt: number;
  versionName: string;
  /** Month → SHA-256 of its canonical bytes. */
  months: Record<string, string>;
  /** That device's settings; only a restore-as reads them, and the web doesn't. */
  settings: Record<string, unknown>;
  ratings: unknown;
}

export const SCHEMA_VERSION = 1;

/** The separator inside an album key: ASCII 0x1F, which cannot occur in a title. */
const KEY_SEPARATOR = '';

/**
 * The people named on a track's credit. Split conservatively, on punctuation
 * rather than on words — the same rule as the phone's `primaryArtist`: `,`,
 * `&`, `x` and the feature markers join two artists, while " and " and
 * " with " are as often part of a band's name. Only the lead artist is kept.
 */
const CREDIT_SEPARATORS = /\s*,\s*|\s+&\s+|\s+x\s+|\s+feat\.?\s+|\s+ft\.?\s+|\s+featuring\s+/i;

export function primaryArtist(credit: string): string | null {
  const name = credit
    .split(CREDIT_SEPARATORS)
    .find((part) => part.trim() !== '')
    ?.trim();
  return name && name.length > 0 ? name : null;
}

/**
 * How an album is filed: its id when there is one (stable across
 * artist-credit variations), falling back to name + artist for entries
 * without one.
 */
export function albumKey(albumId: string | null | undefined, name: string, artist: string): string {
  return albumId ?? `${name.toLowerCase()}${KEY_SEPARATOR}${artist.toLowerCase()}`;
}

/** Which row of the song chart [entry] folds into. Local files fold by title and artist. */
export function trackMergeKey(entry: Pick<TrackEntry, 'id' | 'title' | 'artist'>): string {
  if (entry.id.startsWith('content://') || entry.id.startsWith('file://')) {
    return `local${KEY_SEPARATOR}${albumKey(null, entry.title, entry.artist)}`;
  }
  return entry.id;
}

export function emptyBucket(month: string): StoredBucket {
  return {
    version: SCHEMA_VERSION,
    month,
    tracks: [],
    artists: [],
    albums: [],
    hours: Array.from({ length: 24 }, () => 0),
    days: {},
    trackDays: null,
    artistDays: null,
    albumDays: null,
  };
}

function asDayStats(value: unknown): DayStats {
  if (!value || typeof value !== 'object') return { ms: 0, plays: 0 };
  const v = value as Record<string, unknown>;
  return {
    ms: typeof v.ms === 'number' ? v.ms : 0,
    plays: typeof v.plays === 'number' ? v.plays : 0,
  };
}

function asDayMap(value: unknown): Record<string, DayStats> {
  if (!value || typeof value !== 'object') return {};
  const out: Record<string, DayStats> = {};
  for (const [k, v] of Object.entries(value as Record<string, unknown>)) out[k] = asDayStats(v);
  return out;
}

function asStringMap(value: unknown): Record<string, string> {
  if (!value || typeof value !== 'object') return {};
  const out: Record<string, string> = {};
  for (const [k, v] of Object.entries(value as Record<string, unknown>)) {
    if (typeof v === 'string') out[k] = v;
  }
  return out;
}

function asNumberMap(value: unknown): Record<string, number> {
  if (!value || typeof value !== 'object') return {};
  const out: Record<string, number> = {};
  for (const [k, v] of Object.entries(value as Record<string, unknown>)) {
    if (typeof v === 'number') out[k] = v;
  }
  return out;
}

function asTrack(value: unknown): TrackEntry | null {
  if (!value || typeof value !== 'object') return null;
  const v = value as Record<string, unknown>;
  if (typeof v.id !== 'string' || !v.id) return null;
  return {
    id: v.id,
    title: typeof v.title === 'string' ? v.title : '',
    artist: typeof v.artist === 'string' ? v.artist : '',
    album: typeof v.album === 'string' ? v.album : null,
    albumId: typeof v.albumId === 'string' ? v.albumId : null,
    artistId: typeof v.artistId === 'string' ? v.artistId : null,
    art: typeof v.art === 'string' ? v.art : null,
    ms: typeof v.ms === 'number' ? v.ms : 0,
    plays: typeof v.plays === 'number' ? v.plays : 0,
    last: typeof v.last === 'number' ? v.last : 0,
    days: asDayMap(v.days),
    partyDays: asNumberMap(v.partyDays),
    soulsDays: asNumberMap(v.soulsDays),
  };
}

function asName(value: unknown): NameEntry | null {
  if (!value || typeof value !== 'object') return null;
  const v = value as Record<string, unknown>;
  if (typeof v.name !== 'string') return null;
  return {
    name: v.name,
    sub: typeof v.sub === 'string' ? v.sub : null,
    art: typeof v.art === 'string' ? v.art : null,
    id: typeof v.id === 'string' ? v.id : null,
    ms: typeof v.ms === 'number' ? v.ms : 0,
    plays: typeof v.plays === 'number' ? v.plays : 0,
    key: typeof v.key === 'string' ? v.key : null,
    days: asDayMap(v.days),
  };
}

/** Parses a month the phone (or the web) wrote; lenient about missing fields. */
export function decodeBucket(text: string): StoredBucket | null {
  let parsed: unknown;
  try {
    parsed = JSON.parse(text) as unknown;
  } catch {
    return null;
  }
  if (!parsed || typeof parsed !== 'object') return null;
  const v = parsed as Record<string, unknown>;
  if (typeof v.month !== 'string' || !/^\d{4}-\d{2}$/.test(v.month)) return null;
  const hours = Array.isArray(v.hours) ? v.hours : [];
  return {
    version: typeof v.version === 'number' ? v.version : SCHEMA_VERSION,
    month: v.month,
    tracks: Array.isArray(v.tracks) ? v.tracks.map(asTrack).filter((t): t is TrackEntry => t !== null) : [],
    artists: Array.isArray(v.artists) ? v.artists.map(asName).filter((t): t is NameEntry => t !== null) : [],
    albums: Array.isArray(v.albums) ? v.albums.map(asName).filter((t): t is NameEntry => t !== null) : [],
    hours: Array.from({ length: 24 }, (_, i) => (typeof hours[i] === 'number' ? (hours[i] as number) : 0)),
    days: asNumberMap(v.days),
    trackDays: v.trackDays == null ? null : asDayMap(v.trackDays),
    artistDays: v.artistDays == null ? null : asDayMap(v.artistDays),
    albumDays: v.albumDays == null ? null : asDayMap(v.albumDays),
  };
}

export function decodeManifest(text: string): DeviceManifest | null {
  let parsed: unknown;
  try {
    parsed = JSON.parse(text) as unknown;
  } catch {
    return null;
  }
  if (!parsed || typeof parsed !== 'object') return null;
  const v = parsed as Record<string, unknown>;
  if (typeof v.deviceId !== 'string' || !v.deviceId) return null;
  return {
    schema: typeof v.schema === 'number' ? v.schema : SCHEMA_VERSION,
    deviceId: v.deviceId,
    name: typeof v.name === 'string' ? v.name : '',
    ownerInstall: typeof v.ownerInstall === 'string' ? v.ownerInstall : '',
    updatedAt: typeof v.updatedAt === 'number' ? v.updatedAt : 0,
    versionName: typeof v.versionName === 'string' ? v.versionName : '',
    months: asStringMap(v.months),
    settings: (v.settings as Record<string, unknown>) ?? {},
    ratings: v.ratings ?? null,
  };
}

// ---- Canonical bytes -------------------------------------------------------

/**
 * The month as the phone's serializer writes it: every field, in
 * declaration order. `JSON.stringify` keeps insertion order for string keys,
 * so the literal below is the canonical form.
 */
export function canonicalBucket(bucket: StoredBucket): Record<string, unknown> {
  const track = (t: TrackEntry): Record<string, unknown> => ({
    id: t.id,
    title: t.title,
    artist: t.artist,
    album: t.album,
    albumId: t.albumId,
    artistId: t.artistId,
    art: t.art,
    ms: t.ms,
    plays: t.plays,
    last: t.last,
    days: t.days,
    partyDays: t.partyDays,
    soulsDays: t.soulsDays,
  });
  const name = (n: NameEntry): Record<string, unknown> => ({
    name: n.name,
    sub: n.sub,
    art: n.art,
    id: n.id,
    ms: n.ms,
    plays: n.plays,
    key: n.key,
    days: n.days,
  });
  return {
    version: bucket.version,
    month: bucket.month,
    tracks: bucket.tracks.map(track),
    artists: bucket.artists.map(name),
    albums: bucket.albums.map(name),
    hours: bucket.hours,
    days: bucket.days,
    trackDays: bucket.trackDays,
    artistDays: bucket.artistDays,
    albumDays: bucket.albumDays,
  };
}

export function canonicalBytes(bucket: StoredBucket): Uint8Array {
  return new TextEncoder().encode(JSON.stringify(canonicalBucket(bucket)));
}

/** Hex SHA-256 of [bytes]: what a month is recognised by between syncs. */
export async function sha256Hex(bytes: Uint8Array): Promise<string> {
  const digest = await crypto.subtle.digest('SHA-256', bytes as BufferSource);
  return Array.from(new Uint8Array(digest))
    .map((b) => b.toString(16).padStart(2, '0'))
    .join('');
}

export async function gzip(bytes: Uint8Array): Promise<Uint8Array> {
  const stream = new Blob([bytes as BlobPart]).stream().pipeThrough(new CompressionStream('gzip'));
  return new Uint8Array(await new Response(stream).arrayBuffer());
}

export async function gunzip(bytes: Uint8Array): Promise<Uint8Array> {
  const stream = new Blob([bytes as BlobPart]).stream().pipeThrough(new DecompressionStream('gzip'));
  return new Uint8Array(await new Response(stream).arrayBuffer());
}

// ---- Arithmetic ------------------------------------------------------------

/** [a] and [b] added together. Both must be the same month. */
export function plusBuckets(a: StoredBucket, b: StoredBucket): StoredBucket {
  if (a.month !== b.month) throw new Error(`Can't add ${a.month} to ${b.month}`);
  const tracks = new Map<string, TrackEntry>();
  for (const entry of [...a.tracks, ...b.tracks]) {
    const key = trackMergeKey(entry);
    const existing = tracks.get(key);
    if (!existing) tracks.set(key, structuredClone(entry));
    else absorbTrack(existing, entry);
  }
  const artists = new Map<string, NameEntry>();
  for (const entry of [...a.artists, ...b.artists]) {
    const key = (primaryArtist(entry.name) ?? entry.name).toLowerCase();
    const existing = artists.get(key);
    if (!existing) artists.set(key, structuredClone(entry));
    else absorbName(existing, entry);
  }
  const albums = new Map<string, NameEntry>();
  for (const entry of [...a.albums, ...b.albums]) {
    const key = albumKey(entry.id, entry.name, entry.sub ?? '');
    const existing = albums.get(key);
    if (!existing) albums.set(key, structuredClone(entry));
    else absorbName(existing, entry);
  }
  return {
    version: Math.max(a.version, b.version),
    month: a.month,
    tracks: [...tracks.values()],
    artists: [...artists.values()],
    albums: [...albums.values()],
    hours: Array.from({ length: 24 }, (_, i) => (a.hours[i] ?? 0) + (b.hours[i] ?? 0)),
    days: addNumberMaps(a.days, b.days),
    trackDays: addDayMaps(a.trackDays, b.trackDays),
    artistDays: addDayMaps(a.artistDays, b.artistDays),
    albumDays: addDayMaps(a.albumDays, b.albumDays),
  };
}

/**
 * What [a] has that [b] doesn't: every counter of [b] taken from [a], never
 * below zero, with entries left at nothing dropped. The only use is "what was
 * listened to since [b] was taken", where [b] is an earlier copy of [a] — a
 * counter can only have grown.
 */
export function minusBuckets(a: StoredBucket, b: StoredBucket): StoredBucket {
  if (a.month !== b.month) throw new Error(`Can't subtract ${b.month} from ${a.month}`);
  const oldTracks = new Map(b.tracks.map((t) => [trackMergeKey(t), t]));
  const oldArtists = new Map(b.artists.map((t) => [(primaryArtist(t.name) ?? t.name).toLowerCase(), t]));
  const oldAlbums = new Map(b.albums.map((t) => [albumKey(t.id, t.name, t.sub ?? ''), t]));
  const tracks: TrackEntry[] = [];
  for (const entry of a.tracks) {
    const old = oldTracks.get(trackMergeKey(entry));
    if (!old) {
      tracks.push(structuredClone(entry));
      continue;
    }
    const left = structuredClone(entry);
    left.ms = Math.max(0, left.ms - old.ms);
    left.plays = Math.max(0, left.plays - old.plays);
    left.days = subtractDayMaps(left.days, old.days);
    left.partyDays = subtractNumberMaps(left.partyDays, old.partyDays);
    left.soulsDays = subtractNumberMaps(left.soulsDays, old.soulsDays);
    if (left.ms > 0 || left.plays > 0) tracks.push(left);
  }
  const subtractNames = (
    list: NameEntry[],
    olds: Map<string, NameEntry>,
    keyOf: (entry: NameEntry) => string,
  ): NameEntry[] => {
    const out: NameEntry[] = [];
    for (const entry of list) {
      const old = olds.get(keyOf(entry));
      if (!old) {
        out.push(structuredClone(entry));
        continue;
      }
      const left = structuredClone(entry);
      left.ms = Math.max(0, left.ms - old.ms);
      left.plays = Math.max(0, left.plays - old.plays);
      left.days = subtractDayMaps(left.days, old.days);
      if (left.ms > 0 || left.plays > 0) out.push(left);
    }
    return out;
  };
  const artistKeyOf = (entry: NameEntry): string => (primaryArtist(entry.name) ?? entry.name).toLowerCase();
  const albumKeyOf = (entry: NameEntry): string => albumKey(entry.id, entry.name, entry.sub ?? '');
  return {
    version: a.version,
    month: a.month,
    tracks,
    artists: subtractNames(a.artists, oldArtists, artistKeyOf),
    albums: subtractNames(a.albums, oldAlbums, albumKeyOf),
    hours: Array.from({ length: 24 }, (_, i) => Math.max(0, (a.hours[i] ?? 0) - (b.hours[i] ?? 0))),
    days: subtractNumberMaps(a.days, b.days),
    trackDays: a.trackDays ? subtractDayMaps(a.trackDays, b.trackDays ?? {}) : null,
    artistDays: a.artistDays ? subtractDayMaps(a.artistDays, b.artistDays ?? {}) : null,
    albumDays: a.albumDays ? subtractDayMaps(a.albumDays, b.albumDays ?? {}) : null,
  };
}

/** Whether [bucket] holds no listening at all. */
export function isEmptyBucket(bucket: StoredBucket): boolean {
  return (
    bucket.tracks.length === 0 &&
    bucket.hours.every((h) => h === 0) &&
    Object.values(bucket.days).every((ms) => ms === 0)
  );
}

function absorbTrack(into: TrackEntry, other: TrackEntry): void {
  into.ms += other.ms;
  into.plays += other.plays;
  into.last = Math.max(into.last, other.last);
  if (into.album == null) into.album = other.album;
  if (into.albumId == null) into.albumId = other.albumId;
  if (into.artistId == null) into.artistId = other.artistId;
  if (into.art == null) into.art = other.art;
  for (const [day, stats] of Object.entries(other.days)) {
    const target = (into.days[day] ??= { ms: 0, plays: 0 });
    target.ms += stats.ms;
    target.plays += stats.plays;
  }
  for (const [day, ms] of Object.entries(other.partyDays)) {
    into.partyDays[day] = (into.partyDays[day] ?? 0) + ms;
  }
  for (const [day, ms] of Object.entries(other.soulsDays)) {
    into.soulsDays[day] = (into.soulsDays[day] ?? 0) + ms;
  }
}

function absorbName(into: NameEntry, other: NameEntry): void {
  into.ms += other.ms;
  into.plays += other.plays;
  if (into.art == null) into.art = other.art;
  if (into.id == null) into.id = other.id;
  for (const [day, stats] of Object.entries(other.days)) {
    const target = (into.days[day] ??= { ms: 0, plays: 0 });
    target.ms += stats.ms;
    target.plays += stats.plays;
  }
}

function addNumberMaps(
  a: Record<string, number>,
  b: Record<string, number>,
): Record<string, number> {
  const out: Record<string, number> = { ...a };
  for (const [k, v] of Object.entries(b)) out[k] = (out[k] ?? 0) + v;
  return out;
}

function subtractNumberMaps(
  a: Record<string, number>,
  b: Record<string, number>,
): Record<string, number> {
  const out: Record<string, number> = {};
  for (const [k, v] of Object.entries(a)) {
    const left = v - (b[k] ?? 0);
    if (left > 0) out[k] = left;
  }
  return out;
}

function addDayMaps(
  a: Record<string, DayStats> | null | undefined,
  b: Record<string, DayStats> | null | undefined,
): Record<string, DayStats> | null {
  if (a == null && b == null) return null;
  const out: Record<string, DayStats> = {};
  for (const [k, v] of Object.entries(a ?? {})) out[k] = { ...v };
  for (const [k, v] of Object.entries(b ?? {})) {
    const target = (out[k] ??= { ms: 0, plays: 0 });
    target.ms += v.ms;
    target.plays += v.plays;
  }
  return out;
}

function subtractDayMaps(
  a: Record<string, DayStats>,
  b: Record<string, DayStats>,
): Record<string, DayStats> {
  const out: Record<string, DayStats> = {};
  for (const [k, v] of Object.entries(a)) {
    const old = b[k];
    const ms = v.ms - (old?.ms ?? 0);
    const plays = v.plays - (old?.plays ?? 0);
    if (ms > 0 || plays > 0) out[k] = { ms: Math.max(0, ms), plays: Math.max(0, plays) };
  }
  return out;
}

// ---- Recording --------------------------------------------------------------

/** What the recorder knows about the playing track. */
export interface PlayedTrack {
  id: string;
  title: string;
  artist: string;
  album: string | null;
  albumId: string | null;
  artistId: string | null;
  art: string | null;
}

/**
 * Adds [playedMs] of [track] to [bucket] (mutated in place), exactly as the
 * phone's `ListeningStats.record` does: the track, the lead artist and the
 * album, the hour and day totals, and the per-day sub-buckets.
 *
 * [at] is the wall-clock time the sample belongs to; [countsAsPlay] marks a
 * whole listen (see the recorder). Party/Souls splits are not recorded on
 * the web — it has no Souls playlists and Party time is not tagged here.
 */
export function recordIntoBucket(
  bucket: StoredBucket,
  track: PlayedTrack,
  playedMs: number,
  countsAsPlay: boolean,
  at: Date,
): void {
  if (playedMs <= 0 && !countsAsPlay) return;
  if (!track.id) return;
  const year = at.getFullYear();
  const month = String(at.getMonth() + 1).padStart(2, '0');
  const day = String(at.getDate()).padStart(2, '0');
  const dayKey = `${year}-${month}-${day}`;
  const now = at.getTime();

  const entry = bucket.tracks.find((t) => t.id === track.id) ?? (() => {
    const created: TrackEntry = {
      id: track.id,
      title: track.title,
      artist: track.artist,
      album: track.album,
      albumId: track.albumId,
      artistId: track.artistId,
      art: track.art,
      ms: 0,
      plays: 0,
      last: 0,
      days: {},
      partyDays: {},
      soulsDays: {},
    };
    bucket.tracks.push(created);
    return created;
  })();
  entry.ms += playedMs;
  if (countsAsPlay) entry.plays++;
  entry.last = now;
  if (entry.album == null) entry.album = track.album;
  if (entry.albumId == null) entry.albumId = track.albumId;
  if (entry.artistId == null) entry.artistId = track.artistId;
  if (entry.art == null) entry.art = track.art;
  addDay(entry.days, dayKey, playedMs, countsAsPlay);

  const lead = primaryArtist(track.artist);
  if (lead) {
    const key = lead.toLowerCase();
    const artist = bucket.artists.find((a) => (primaryArtist(a.name) ?? a.name).toLowerCase() === key) ?? (() => {
      const created: NameEntry = { name: lead, sub: null, art: track.art, id: track.artistId, ms: 0, plays: 0, key, days: {} };
      bucket.artists.push(created);
      return created;
    })();
    artist.ms += playedMs;
    if (countsAsPlay) artist.plays++;
    if (artist.id == null) artist.id = track.artistId;
    addDay(artist.days, dayKey, playedMs, countsAsPlay);
    bucket.artistDays = addDay(bucket.artistDays ?? {}, dayKey, playedMs, countsAsPlay);
  }

  if (track.album?.trim()) {
    const key = albumKey(track.albumId, track.album, track.artist);
    const album = bucket.albums.find((a) => albumKey(a.id, a.name, a.sub ?? '') === key) ?? (() => {
      const created: NameEntry = { name: track.album as string, sub: track.artist, art: track.art, id: track.albumId, ms: 0, plays: 0, key, days: {} };
      bucket.albums.push(created);
      return created;
    })();
    album.ms += playedMs;
    if (countsAsPlay) album.plays++;
    if (album.id == null) album.id = track.albumId;
    addDay(album.days, dayKey, playedMs, countsAsPlay);
    bucket.albumDays = addDay(bucket.albumDays ?? {}, dayKey, playedMs, countsAsPlay);
  }

  bucket.hours[at.getHours()] = (bucket.hours[at.getHours()] ?? 0) + playedMs;
  bucket.days[at.getDate()] = (bucket.days[at.getDate()] ?? 0) + playedMs;
  bucket.trackDays = addDay(bucket.trackDays ?? {}, dayKey, playedMs, countsAsPlay);
}

function addDay(
  days: Record<string, DayStats>,
  dayKey: string,
  ms: number,
  plays: boolean,
): Record<string, DayStats> {
  const target = (days[dayKey] ??= { ms: 0, plays: 0 });
  target.ms += ms;
  if (plays) target.plays++;
  return days;
}

// ---- Summarising (the Replay page) ------------------------------------------

export interface RankedSong {
  id: string;
  title: string;
  artist: string;
  album: string | null;
  albumId: string | null;
  artistId: string | null;
  art: string | null;
  ms: number;
  plays: number;
}

export interface RankedEntry {
  title: string;
  subtitle: string | null;
  artworkUrl: string | null;
  browseId: string | null;
  ms: number;
  plays: number;
}

export interface ReplaySummary {
  totalMs: number;
  totalPlays: number;
  songs: RankedSong[];
  artists: RankedEntry[];
  albums: RankedEntry[];
  hourOfDay: number[];
  busiestDay: string | null;
  busiestDayMs: number;
  distinctSongs: number;
  distinctArtists: number;
  distinctAlbums: number;
  /** The earliest month with anything in it, `YYYY-MM`. */
  since: string | null;
}

export type ReplayPeriod = 'week' | 'month' | 'year' | 'all';

/** The inclusive date range a period covers, or null for all time. */
export function periodRange(period: ReplayPeriod, today: Date): [Date, Date] | null {
  const startOfDay = (d: Date) => new Date(d.getFullYear(), d.getMonth(), d.getDate());
  const endOfDay = (d: Date) => new Date(d.getFullYear(), d.getMonth(), d.getDate(), 23, 59, 59, 999);
  switch (period) {
    case 'week': {
      // Monday..today, as on the phone.
      const day = (today.getDay() + 6) % 7;
      const monday = new Date(today);
      monday.setDate(today.getDate() - day);
      return [startOfDay(monday), endOfDay(today)];
    }
    case 'month':
      return [
        startOfDay(new Date(today.getFullYear(), today.getMonth(), 1)),
        endOfDay(new Date(today.getFullYear(), today.getMonth() + 1, 0)),
      ];
    case 'year':
      return [startOfDay(new Date(today.getFullYear(), 0, 1)), endOfDay(new Date(today.getFullYear(), 11, 31))];
    case 'all':
      return null;
  }
}

function inRange(dateStr: string, range: [Date, Date] | null): boolean {
  if (!range) return true;
  const date = new Date(`${dateStr}T00:00:00`);
  if (Number.isNaN(date.getTime())) return false;
  return date >= range[0] && date <= range[1];
}

/**
 * Merges [buckets] (own months plus every other device's) into the charts a
 * Replay draws, for [period]. Day-level sub-buckets filter a week; without
 * them the whole totals stand in, as on the phone.
 */
export function summarizeBuckets(buckets: StoredBucket[], period: ReplayPeriod, today = new Date()): ReplaySummary {
  const range = periodRange(period, today);
  const inPeriod = (month: string): boolean => {
    if (!range) return true;
    const start = `${range[0].getFullYear()}-${String(range[0].getMonth() + 1).padStart(2, '0')}`;
    const end = `${range[1].getFullYear()}-${String(range[1].getMonth() + 1).padStart(2, '0')}`;
    return month >= start && month <= end;
  };

  const tracks = new Map<string, TrackEntry>();
  const artists = new Map<string, NameEntry>();
  const albums = new Map<string, NameEntry>();
  const hours = Array.from({ length: 24 }, () => 0);
  const dayMs = new Map<string, number>();
  let since: string | null = null;

    const relevant = buckets.filter((b) => inPeriod(b.month));
  for (const bucket of relevant) {
    if (bucket.tracks.length > 0 || Object.values(bucket.days).some((ms) => ms > 0)) {
      if (since === null || bucket.month < since) since = bucket.month;
    }
    for (const entry of bucket.tracks) {
      const key = trackMergeKey(entry);
      const existing = tracks.get(key);
      if (!existing) tracks.set(key, structuredClone(entry));
      else absorbTrack(existing, entry);
    }
    for (const entry of bucket.artists) {
      const key = (primaryArtist(entry.name) ?? entry.name).toLowerCase();
      const existing = artists.get(key);
      if (!existing) artists.set(key, structuredClone(entry));
      else absorbName(existing, entry);
    }
    for (const entry of bucket.albums) {
      const key = albumKey(entry.id, entry.name, entry.sub ?? '');
      const existing = albums.get(key);
      if (!existing) albums.set(key, structuredClone(entry));
      else absorbName(existing, entry);
    }
    bucket.hours.forEach((ms, i) => {
      hours[i] = (hours[i] ?? 0) + ms;
    });
    for (const [day, ms] of Object.entries(bucket.days)) {
      const date = `${bucket.month}-${String(day).padStart(2, '0')}`;
      if (inRange(date, range)) dayMs.set(date, (dayMs.get(date) ?? 0) + ms);
    }
  }

  // For a week, totals come from the per-day sub-buckets, not the whole month.
  const weekTotals = (entry: TrackEntry | NameEntry): [number, number] => {
    if (period !== 'week') return [entry.ms, entry.plays];
    if (Object.keys(entry.days).length === 0) return [entry.ms, entry.plays];
    let ms = 0;
    let plays = 0;
    for (const [date, stats] of Object.entries(entry.days)) {
      if (inRange(date, range)) {
        ms += stats.ms;
        plays += stats.plays;
      }
    }
    return [ms, plays];
  };

  const songs: RankedSong[] = [...tracks.values()]
    .map((entry) => {
      const [ms, plays] = weekTotals(entry);
      return { entry, ms, plays };
    })
    .filter(({ ms }) => ms > 0)
    .sort((a, b) => b.ms - a.ms || b.plays - a.plays)
    .map(({ entry, ms, plays }) => ({
      id: entry.id,
      title: entry.title,
      artist: entry.artist,
      album: entry.album,
      albumId: entry.albumId,
      artistId: entry.artistId,
      art: entry.art,
      ms,
      plays,
    }));

  const rankNames = (entries: Map<string, NameEntry>): RankedEntry[] =>
    [...entries.values()]
      .map((entry) => {
        const [ms, plays] = weekTotals(entry);
        return { entry, ms, plays };
      })
      .filter(({ ms }) => ms > 0)
      .sort((a, b) => b.ms - a.ms || b.plays - a.plays)
      .map(({ entry, ms, plays }) => ({
        title: entry.name,
        subtitle: entry.sub,
        artworkUrl: entry.art,
        browseId: entry.id,
        ms,
        plays,
      }));

  // Albums with the same title and artist fold into one row, as on the phone.
  const foldedAlbums = new Map<string, NameEntry>();
  for (const entry of albums.values()) {
    const key = albumKey(null, entry.name, entry.sub ?? '');
    const existing = foldedAlbums.get(key);
    if (!existing) foldedAlbums.set(key, structuredClone(entry));
    else absorbName(existing, entry);
  }

  let busiestDay: string | null = null;
  let busiestDayMs = 0;
  for (const [date, ms] of dayMs) {
    if (ms > busiestDayMs) {
      busiestDay = date;
      busiestDayMs = ms;
    }
  }

  return {
    totalMs: songs.reduce((sum, s) => sum + s.ms, 0),
    totalPlays: songs.reduce((sum, s) => sum + s.plays, 0),
    songs,
    artists: rankNames(artists),
    albums: rankNames(foldedAlbums),
    hourOfDay: hours,
    busiestDay,
    busiestDayMs,
    distinctSongs: songs.length,
    distinctArtists: rankNames(artists).length,
    distinctAlbums: rankNames(foldedAlbums).length,
    since,
  };
}
