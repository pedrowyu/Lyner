// The Souls API on Cloudflare (Pages Functions + D1). Same routes, payloads,
// status codes and limits as backend/souls/service.go, so the Android client
// works against either — except the member photos (profile.avatar, view.avatars,
// view.you and PUT /:id/me), which only this deployment has; the client treats
// them as optional. Storage is one D1 row per connection; tokens and the
// invitation are stored only as SHA-256 digests.

import { compare, HistoryError, MaxArtists, MaxTracks } from "./match.js";

const INVITE_TTL = 24 * 60 * 60;
const MAX_CONNECTIONS = 50000;
const MAX_EDITED_TRACKS = 200;
const MAX_ARTWORK_BYTES = 512 * 1024;
const MAX_BODY = 1024 * 1024;
const RATE_PER_MINUTE = 90;
const SECRET = /^[a-f0-9]{64}$/;
const encoder = new TextEncoder();

export const now = (env) => (env.NOW ? env.NOW() : Math.floor(Date.now() / 1000));

export function reply(status, value) {
  return new Response(JSON.stringify(value), {
    status,
    headers: {
      "Content-Type": "application/json",
      "Cache-Control": "no-store",
      "X-Content-Type-Options": "nosniff",
    },
  });
}
export const fail = (status, message) => reply(status, { message });

// CORS for the profiles API: the web player at lyner-web.pages.dev calls
// this API cross-origin (the site lives at lyner.pages.dev), and its POSTs
// carry JSON plus an Authorization header, so the browser preflights them.
// Only the two origins below are ever echoed back — never `*`, never an
// arbitrary Origin. The Souls API (handle() in this file) does not use
// these helpers: its clients are same-origin or native, so it stays as is.
const CORS_ORIGINS = ["https://lyner-web.pages.dev", "http://localhost:5173"];
const CORS_METHODS = "GET, POST, PUT, DELETE, OPTIONS";
const CORS_HEADERS = "Content-Type, Authorization";

/** CORS response headers for a request, or null when its Origin is not allowed. */
export function corsHeaders(request) {
  const origin = request.headers.get("Origin");
  if (!origin || !CORS_ORIGINS.includes(origin)) return null;
  return { "Access-Control-Allow-Origin": origin, Vary: "Origin" };
}

/** The 204 answer to a CORS preflight from an allowed origin, else null. */
export function preflight(request) {
  if (request.method !== "OPTIONS") return null;
  const headers = corsHeaders(request);
  if (!headers) return null;
  return new Response(null, {
    status: 204,
    headers: {
      ...headers,
      "Access-Control-Allow-Methods": CORS_METHODS,
      "Access-Control-Allow-Headers": CORS_HEADERS,
      "Access-Control-Max-Age": "86400",
    },
  });
}

/** Attach the CORS headers for [request] to [response]; a no-op for other origins. */
export function withCors(request, response) {
  const headers = corsHeaders(request);
  if (headers) for (const [k, v] of Object.entries(headers)) response.headers.set(k, v);
  return response;
}

export function secret() {
  const bytes = new Uint8Array(32);
  crypto.getRandomValues(bytes);
  return [...bytes].map((b) => b.toString(16).padStart(2, "0")).join("");
}

export async function digest(value) {
  const hash = await crypto.subtle.digest("SHA-256", encoder.encode(value));
  return [...new Uint8Array(hash)].map((b) => b.toString(16).padStart(2, "0")).join("");
}

const bytes = (s) => encoder.encode(s).length;
export const clean = (v, n) => typeof v === "string" && bytes(v) <= n && !v.includes("\0");
const isWeight = (w) => Number.isSafeInteger(w) && w > 0 && w <= 315360000000;

/** Exactly these keys, like Go's DisallowUnknownFields. */
export function only(obj, keys) {
  return obj !== null && typeof obj === "object" && !Array.isArray(obj) &&
    Object.keys(obj).every((k) => keys.includes(k));
}

export function httpsArtwork(v) {
  if (v === undefined || v === "") return true;
  if (typeof v !== "string" || v.length > 2048) return false;
  try {
    const u = new URL(v);
    return u.protocol === "https:" && u.hostname !== "" && u.username === "" && u.password === "";
  } catch {
    return false;
  }
}

export function validTrack(t) {
  return only(t, ["id", "title", "artist", "artwork", "weight", "source"]) &&
    typeof t.id === "string" && t.id.trim() !== "" && clean(t.id, 128) &&
    typeof t.title === "string" && t.title.trim() !== "" && clean(t.title, 500) &&
    (t.artist === undefined || clean(t.artist, 500)) && httpsArtwork(t.artwork);
}

function validProfile(p) {
  if (!only(p, ["name", "tracks", "artists", "avatar"])) return false;
  if (typeof p.name !== "string" || p.name.trim() === "" || !clean(p.name, 120)) return false;
  if (!httpsArtwork(p.avatar)) return false;
  if (!Array.isArray(p.tracks) || p.tracks.length === 0 || p.tracks.length > MaxTracks) return false;
  if (p.artists !== undefined && p.artists !== null && (!Array.isArray(p.artists) || p.artists.length > MaxArtists)) return false;
  for (const t of p.tracks) if (!validTrack(t) || "source" in t || !isWeight(t.weight)) return false;
  for (const a of p.artists ?? []) {
    if (!only(a, ["name", "artwork", "weight"]) || typeof a.name !== "string" || a.name.trim() === "" ||
        !clean(a.name, 300) || !httpsArtwork(a.artwork) || !isWeight(a.weight)) return false;
  }
  return true;
}

/** Width and height of a PNG or JPEG, or null. */
function imageSize(data, kind) {
  if (kind === "png") {
    const sig = [0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a];
    if (data.length < 24 || !sig.every((b, i) => data[i] === b)) return null;
    const v = new DataView(data.buffer, data.byteOffset);
    return [v.getUint32(16), v.getUint32(20)];
  }
  if (data[0] !== 0xff || data[1] !== 0xd8) return null;
  let i = 2;
  while (i + 9 < data.length) {
    if (data[i] !== 0xff) return null;
    const marker = data[i + 1];
    if (marker === 0xd8 || (marker >= 0xd0 && marker <= 0xd7) || marker === 0x01) { i += 2; continue; }
    const len = (data[i + 2] << 8) | data[i + 3];
    if (marker >= 0xc0 && marker <= 0xcf && marker !== 0xc4 && marker !== 0xc8 && marker !== 0xcc) {
      return [(data[i + 7] << 8) | data[i + 8], (data[i + 5] << 8) | data[i + 6]];
    }
    i += 2 + len;
  }
  return null;
}

export function validCover(v) {
  if (v === undefined || v === "") return true;
  if (typeof v !== "string") return false;
  const comma = v.indexOf(",");
  const head = v.slice(0, comma);
  if (comma < 0 || (head !== "data:image/jpeg;base64" && head !== "data:image/png;base64")) return false;
  let data;
  try {
    data = Uint8Array.from(atob(v.slice(comma + 1)), (c) => c.charCodeAt(0));
  } catch {
    return false;
  }
  if (data.length > MAX_ARTWORK_BYTES) return false;
  const size = imageSize(data, head === "data:image/png;base64" ? "png" : "jpeg");
  return !!size && size[0] > 0 && size[1] > 0 && size[0] <= 2048 && size[1] <= 2048;
}

export async function readJson(request) {
  const length = Number(request.headers.get("Content-Length") ?? 0);
  if (length > MAX_BODY) return undefined;
  const text = await request.text();
  if (bytes(text) > MAX_BODY) return undefined;
  try {
    return JSON.parse(text);
  } catch {
    return undefined;
  }
}

/** 90 requests a minute per address; health checks are free. */
export async function limited(request, env) {
  const ip = request.headers.get("CF-Connecting-IP") ?? "local";
  const window = Math.floor(now(env) / 60);
  const row = await env.DB.prepare(
    "INSERT INTO rate (key, slot, count) VALUES (?1, ?2, 1) " +
      "ON CONFLICT(key) DO UPDATE SET count = CASE WHEN rate.slot = excluded.slot THEN rate.count + 1 ELSE 1 END, " +
      "slot = excluded.slot RETURNING count",
  ).bind(ip, window).first();
  if (Math.random() < 0.01) {
    await env.DB.prepare("DELETE FROM rate WHERE slot < ?1").bind(window - 1).run();
  }
  return (row?.count ?? 0) > RATE_PER_MINUTE;
}

async function sweep(env) {
  await env.DB.prepare("DELETE FROM souls WHERE pending IS NOT NULL AND expires_at <= ?1").bind(now(env)).run();
}

async function authorized(request, env, id) {
  const auth = request.headers.get("Authorization") ?? "";
  if (!auth.startsWith("Bearer ")) return null;
  const token = auth.slice(7);
  if (!SECRET.test(token) || !SECRET.test(id)) return null;
  const row = await env.DB.prepare("SELECT * FROM souls WHERE id = ?1").bind(id).first();
  if (!row) return null;
  const hash = await digest(token);
  if (hash !== row.token0 && hash !== row.token1) return null;
  if (row.pending !== null && row.expires_at <= now(env)) return null;
  // Which member is asking: 0 made the invitation, 1 accepted it.
  row.slot = hash === row.token0 ? 0 : 1;
  return row;
}

/** The stored view as one member sees it: plus which of the two they are. */
const viewFor = (view, slot) => ({ ...view, you: slot });

async function create(request, env) {
  const req = await readJson(request);
  if (!only(req, ["consent", "profile", "invite"])) return fail(400, "Invalid request");
  if (req.consent !== true || !validProfile(req.profile)) return fail(422, "Consent and listening history required");
  await sweep(env);
  const count = await env.DB.prepare("SELECT COUNT(*) AS n FROM souls").first();
  if ((count?.n ?? 0) >= MAX_CONNECTIONS) return fail(503, "Souls capacity reached");
  const id = secret(), token = secret(), invite = secret();
  const view = { id, members: [req.profile.name], avatars: [req.profile.avatar ?? ""], expiresAt: now(env) + INVITE_TTL };
  await env.DB.prepare(
    "INSERT INTO souls (id, view, token0, token1, invite_hash, pending, expires_at, revision) VALUES (?1, ?2, ?3, '', ?4, ?5, ?6, 0)",
  ).bind(id, JSON.stringify(view), await digest(token), await digest(invite), JSON.stringify(req.profile), view.expiresAt).run();
  return reply(201, { view: viewFor(view, 0), token, invite });
}

async function accept(request, env) {
  const req = await readJson(request);
  if (!only(req, ["consent", "profile", "invite"])) return fail(400, "Invalid request");
  if (req.consent !== true || !validProfile(req.profile) || typeof req.invite !== "string" || !SECRET.test(req.invite)) {
    return fail(422, "Consent, valid invite and listening history required");
  }
  await sweep(env);
  const hash = await digest(req.invite);
  const row = await env.DB.prepare(
    "SELECT * FROM souls WHERE invite_hash = ?1 AND pending IS NOT NULL AND expires_at > ?2",
  ).bind(hash, now(env)).first();
  if (!row) return fail(404, "Invitation expired or already used");
  const pending = JSON.parse(row.pending);
  let match;
  try {
    match = compare(pending, req.profile);
  } catch (e) {
    if (e instanceof HistoryError) return fail(422, "Insufficient listening history");
    throw e;
  }
  const token = secret();
  const view = {
    id: row.id,
    members: [pending.name, req.profile.name],
    avatars: [pending.avatar ?? "", req.profile.avatar ?? ""],
    match,
    playlist: { title: pending.name + " + " + req.profile.name, description: "", tracks: match.playlist, revision: 1 },
  };
  // Conditional on the invitation still being open, so two phones racing
  // for one invite cannot both join.
  const result = await env.DB.prepare(
    "UPDATE souls SET view = ?1, token1 = ?2, invite_hash = '', pending = NULL, expires_at = 0, revision = 1 " +
      "WHERE id = ?3 AND invite_hash = ?4 AND pending IS NOT NULL",
  ).bind(JSON.stringify(view), await digest(token), row.id, hash).run();
  if ((result.meta?.changes ?? 0) !== 1) return fail(404, "Invitation expired or already used");
  return reply(201, { view: viewFor(view, 1), token });
}

async function get(request, env, id) {
  const row = await authorized(request, env, id);
  if (!row) return fail(404, "Souls not found");
  return reply(200, viewFor(JSON.parse(row.view), row.slot));
}

async function edit(request, env, id) {
  const p = await readJson(request);
  if (!only(p, ["title", "description", "artwork", "tracks", "revision"])) return fail(400, "Invalid request");
  if (typeof p.title !== "string" || p.title.trim() === "" || !clean(p.title, 300) ||
      (p.description !== undefined && !clean(p.description, 1000)) ||
      !Array.isArray(p.tracks ?? []) || (p.tracks ?? []).length > MAX_EDITED_TRACKS || !validCover(p.artwork) ||
      !Number.isSafeInteger(p.revision) || p.revision < 0) {
    return fail(422, "Invalid playlist");
  }
  const seen = new Set();
  const tracks = [];
  const sources = [];
  for (const t of p.tracks ?? []) {
    if (!validTrack(t) || seen.has(t.id)) return fail(422, "Invalid or duplicate track");
    seen.add(t.id);
    // A track keeps who it came from; a new one is the saver's.
    const source = ["both", "first", "second", "added"].includes(t.source) ? t.source : null;
    sources.push(source);
    const out = { id: t.id, title: t.title, artist: t.artist ?? "", weight: 0, source: source ?? "added" };
    if (t.artwork) out.artwork = t.artwork;
    tracks.push(out);
  }
  const row = await authorized(request, env, id);
  if (!row) return fail(404, "Souls not found");
  const view = JSON.parse(row.view);
  if (!view.playlist) return fail(409, "Invitation pending");
  if (p.revision !== row.revision) return fail(409, "Playlist changed; reload and retry");
  tracks.forEach((t, i) => { if (sources[i] === null) t.source = row.slot === 0 ? "first" : "second"; });
  const playlist = { title: p.title, description: p.description ?? "", tracks, revision: p.revision + 1 };
  if (p.artwork) playlist.artwork = p.artwork;
  view.playlist = playlist;
  // Compare-and-set on the revision: a simultaneous save from the other
  // phone gets the 409 instead of silently overwriting this one.
  const result = await env.DB.prepare("UPDATE souls SET view = ?1, revision = ?2 WHERE id = ?3 AND revision = ?4")
    .bind(JSON.stringify(view), playlist.revision, id, p.revision).run();
  if ((result.meta?.changes ?? 0) !== 1) return fail(409, "Playlist changed; reload and retry");
  return reply(200, viewFor(view, row.slot));
}

/** PUT /api/souls/:id/me — a member's own photo, shown beside the songs they brought. */
async function me(request, env, id) {
  const p = await readJson(request);
  if (!only(p, ["avatar"]) || !httpsArtwork(p.avatar)) return fail(422, "Invalid avatar");
  const row = await authorized(request, env, id);
  if (!row) return fail(404, "Souls not found");
  const view = JSON.parse(row.view);
  const avatars = Array.isArray(view.avatars) ? view.avatars.slice(0, 2) : [];
  while (avatars.length < 2) avatars.push("");
  avatars[row.slot] = p.avatar ?? "";
  view.avatars = avatars;
  // Not a playlist edit: the revision stays, so nobody's open edit conflicts.
  await env.DB.prepare("UPDATE souls SET view = ?1 WHERE id = ?2").bind(JSON.stringify(view), id).run();
  return reply(200, viewFor(view, row.slot));
}

async function leave(request, env, id) {
  const row = await authorized(request, env, id);
  if (!row) return fail(404, "Souls not found");
  await env.DB.prepare("DELETE FROM souls WHERE id = ?1").bind(id).run();
  return reply(200, { ok: true });
}

/** Routes /api/souls/*. */
export async function handle(request, env) {
  const url = new URL(request.url);
  const path = url.pathname.replace(/\/+$/, "");
  const method = request.method;
  try {
    if (path === "/api/souls/health" && method === "GET") return reply(200, { ok: true });
    if (!env.DB) return fail(503, "Storage unavailable");
    if (await limited(request, env)) {
      const r = fail(429, "Rate limit exceeded");
      r.headers.set("Retry-After", "60");
      return r;
    }
    if (path === "/api/souls" && method === "POST") return await create(request, env);
    if (path === "/api/souls/accept" && method === "POST") return await accept(request, env);
    const m = path.match(/^\/api\/souls\/([^/]+)(\/playlist|\/me)?$/);
    if (m) {
      const id = m[1];
      if (!m[2] && method === "GET") return await get(request, env, id);
      if (!m[2] && method === "DELETE") return await leave(request, env, id);
      if (m[2] === "/playlist" && method === "PUT") return await edit(request, env, id);
      if (m[2] === "/me" && method === "PUT") return await me(request, env, id);
    }
    return fail(404, "Not found");
  } catch {
    return fail(503, "Storage unavailable");
  }
}
