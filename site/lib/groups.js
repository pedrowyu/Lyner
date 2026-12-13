// Collaborative playlists on Cloudflare (Pages Functions + D1): one playlist,
// up to ten members, everyone can add songs, and every song remembers who
// brought it. Built on the Souls service's rules (lib/service.js): tokens and
// the invitation are stored only as SHA-256 digests, the same rate limit,
// the same track and cover validation, compare-and-set on the revision.

import {
  clean, digest, fail, httpsArtwork, limited, now, only, readJson, reply, secret, validCover, validTrack,
} from "./service.js";

const MAX_GROUPS = 50000;
const MAX_MEMBERS = 10;
const MAX_TRACKS = 200;
const SECRET = /^[a-f0-9]{64}$/;

function validMember(p) {
  return only(p, ["name", "avatar"]) && typeof p.name === "string" && p.name.trim() !== "" &&
    clean(p.name, 120) && httpsArtwork(p.avatar);
}

/** The stored view as one member sees it: plus which member they are. */
const viewFor = (view, slot) => ({ ...view, you: slot });

async function authorized(request, env, id) {
  const auth = request.headers.get("Authorization") ?? "";
  if (!auth.startsWith("Bearer ")) return null;
  const token = auth.slice(7);
  if (!SECRET.test(token) || !SECRET.test(id)) return null;
  const row = await env.DB.prepare("SELECT * FROM groups WHERE id = ?1").bind(id).first();
  if (!row) return null;
  const hash = await digest(token);
  const slot = JSON.parse(row.tokens).indexOf(hash);
  if (slot < 0) return null;
  row.slot = slot;
  return row;
}

async function create(request, env) {
  const req = await readJson(request);
  if (!only(req, ["title", "member"]) || typeof req.title !== "string" || req.title.trim() === "" ||
      !clean(req.title, 300) || !validMember(req.member)) {
    return fail(422, "Title and member name required");
  }
  const count = await env.DB.prepare("SELECT COUNT(*) AS n FROM groups").first();
  if ((count?.n ?? 0) >= MAX_GROUPS) return fail(503, "Capacity reached");
  const id = secret(), token = secret(), invite = secret();
  const view = {
    id,
    kind: "group",
    members: [{ name: req.member.name, avatar: req.member.avatar ?? "" }],
    playlist: { title: req.title.trim(), description: "", tracks: [], revision: 1 },
  };
  await env.DB.prepare("INSERT INTO groups (id, view, tokens, invite_hash, revision) VALUES (?1, ?2, ?3, ?4, 1)")
    .bind(id, JSON.stringify(view), JSON.stringify([await digest(token)]), await digest(invite)).run();
  return reply(201, { view: viewFor(view, 0), token, invite });
}

async function join(request, env) {
  const req = await readJson(request);
  if (!only(req, ["invite", "member"]) || typeof req.invite !== "string" || !SECRET.test(req.invite) ||
      !validMember(req.member)) {
    return fail(422, "Valid invite and member name required");
  }
  const row = await env.DB.prepare("SELECT * FROM groups WHERE invite_hash = ?1").bind(await digest(req.invite)).first();
  if (!row) return fail(404, "Invitation not found");
  const view = JSON.parse(row.view);
  const tokens = JSON.parse(row.tokens);
  if (tokens.filter((t) => t !== "").length >= MAX_MEMBERS) return fail(409, "Playlist is full");
  const token = secret();
  tokens.push(await digest(token));
  view.members.push({ name: req.member.name, avatar: req.member.avatar ?? "" });
  // Conditional on nothing having changed since it was read, so two joins at
  // once cannot overwrite each other's slot.
  const result = await env.DB.prepare("UPDATE groups SET view = ?1, tokens = ?2 WHERE id = ?3 AND tokens = ?4")
    .bind(JSON.stringify(view), JSON.stringify(tokens), row.id, row.tokens).run();
  if ((result.meta?.changes ?? 0) !== 1) return fail(409, "Try again");
  return reply(201, { view: viewFor(view, tokens.length - 1), token, invite: req.invite });
}

async function get(request, env, id) {
  const row = await authorized(request, env, id);
  if (!row) return fail(404, "Playlist not found");
  return reply(200, viewFor(JSON.parse(row.view), row.slot));
}

async function edit(request, env, id) {
  const p = await readJson(request);
  if (!only(p, ["title", "description", "artwork", "tracks", "revision"])) return fail(400, "Invalid request");
  if (typeof p.title !== "string" || p.title.trim() === "" || !clean(p.title, 300) ||
      (p.description !== undefined && !clean(p.description, 1000)) ||
      !Array.isArray(p.tracks ?? []) || (p.tracks ?? []).length > MAX_TRACKS || !validCover(p.artwork) ||
      !Number.isSafeInteger(p.revision) || p.revision < 0) {
    return fail(422, "Invalid playlist");
  }
  const row = await authorized(request, env, id);
  if (!row) return fail(404, "Playlist not found");
  const view = JSON.parse(row.view);
  if (p.revision !== row.revision) return fail(409, "Playlist changed; reload and retry");
  const seen = new Set();
  const tracks = [];
  for (const t of p.tracks ?? []) {
    // Souls' track fields are accepted and dropped, so one editor serves both.
    const { by, source: _source, weight: _weight, ...rest } = t ?? {};
    if (!validTrack(rest) || seen.has(t.id)) return fail(422, "Invalid or duplicate track");
    seen.add(t.id);
    // A song keeps who brought it; a new one is the saver's.
    const credited = Number.isSafeInteger(by) && by >= 0 && by < view.members.length ? by : row.slot;
    const out = { id: t.id, title: t.title, artist: t.artist ?? "", by: credited };
    if (t.artwork) out.artwork = t.artwork;
    tracks.push(out);
  }
  const playlist = { title: p.title.trim(), description: p.description ?? "", tracks, revision: p.revision + 1 };
  if (p.artwork) playlist.artwork = p.artwork;
  view.playlist = playlist;
  const result = await env.DB.prepare("UPDATE groups SET view = ?1, revision = ?2 WHERE id = ?3 AND revision = ?4")
    .bind(JSON.stringify(view), playlist.revision, id, p.revision).run();
  if ((result.meta?.changes ?? 0) !== 1) return fail(409, "Playlist changed; reload and retry");
  return reply(200, viewFor(view, row.slot));
}

async function me(request, env, id) {
  const p = await readJson(request);
  if (!validMember(p)) return fail(422, "Invalid member");
  const row = await authorized(request, env, id);
  if (!row) return fail(404, "Playlist not found");
  const view = JSON.parse(row.view);
  view.members[row.slot] = { name: p.name, avatar: p.avatar ?? "" };
  await env.DB.prepare("UPDATE groups SET view = ?1 WHERE id = ?2").bind(JSON.stringify(view), id).run();
  return reply(200, viewFor(view, row.slot));
}

/** Leaving keeps the songs and their credit; the playlist goes when the last member leaves. */
async function leave(request, env, id) {
  const row = await authorized(request, env, id);
  if (!row) return fail(404, "Playlist not found");
  const tokens = JSON.parse(row.tokens);
  tokens[row.slot] = "";
  if (tokens.every((t) => t === "")) {
    await env.DB.prepare("DELETE FROM groups WHERE id = ?1").bind(id).run();
  } else {
    const view = JSON.parse(row.view);
    view.members[row.slot] = { ...view.members[row.slot], left: true };
    await env.DB.prepare("UPDATE groups SET view = ?1, tokens = ?2 WHERE id = ?3")
      .bind(JSON.stringify(view), JSON.stringify(tokens), id).run();
  }
  return reply(200, { ok: true });
}

/** Routes /api/groups/*. */
export async function handleGroups(request, env) {
  const url = new URL(request.url);
  const path = url.pathname.replace(/\/+$/, "");
  const method = request.method;
  try {
    if (!env.DB) return fail(503, "Storage unavailable");
    if (await limited(request, env)) {
      const r = fail(429, "Rate limit exceeded");
      r.headers.set("Retry-After", "60");
      return r;
    }
    if (path === "/api/groups" && method === "POST") return await create(request, env);
    if (path === "/api/groups/join" && method === "POST") return await join(request, env);
    const m = path.match(/^\/api\/groups\/([^/]+)(\/playlist|\/me)?$/);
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
