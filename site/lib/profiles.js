// Lyner profiles on Cloudflare (Pages Functions + D1): a page per listener
// with a banner, a photo, an @handle, followers and the playlists they chose
// to make public.
//
// Sign-in is the Google account the app already uses for its Drive backup:
// the app sends a Google access token once, this asks Google (Drive's
// about.get, which the backup's drive.appdata scope allows) whose it is, and
// hands back a session token of its own. Only the session's SHA-256 is kept,
// as Souls keeps its tokens. Google's token is never stored.

/** A playlist with no cover of its own shows its first song's. */
export function coverOf(p) {
  if (p.cover) return p.cover;
  try { return JSON.parse(p.tracks).find((t) => t.artwork)?.artwork ?? ""; } catch { return ""; }
}

import { SOCIAL_CLEANUP, followed, handleSocial } from "./social.js";
import { clean, digest, fail, limited, now, only, preflight, readJson, reply, secret, validCover, withCors } from "./service.js";

const HANDLE = /^[a-z0-9_.]{3,20}$/;
const RESERVED = new Set(["admin", "lyner", "souls", "grupo", "suporte", "support", "api", "settings", "perfil", "profile"]);
const MAX_PUBLIC_PLAYLISTS = 100;
const MAX_TRACKS = 200;
const PAGE = 100;

/** Whose Google account an access token is for, from Drive's about.get. */
async function googleAccount(token, env) {
  if (env.GOOGLE_ABOUT) return env.GOOGLE_ABOUT(token);
  const res = await fetch("https://www.googleapis.com/drive/v3/about?fields=user(permissionId,displayName,photoLink)", {
    headers: { Authorization: "Bearer " + token },
  });
  if (!res.ok) return null;
  const user = (await res.json())?.user;
  return user?.permissionId ? user : null;
}

async function session(request, env) {
  const auth = request.headers.get("Authorization") ?? "";
  if (!auth.startsWith("Bearer ")) return null;
  const token = auth.slice(7);
  if (!/^[a-f0-9]{64}$/.test(token)) return null;
  const row = await env.DB.prepare(
    "SELECT p.* FROM profile_sessions s JOIN profiles p ON p.id = s.profile_id WHERE s.token_hash = ?1",
  ).bind(await digest(token)).first();
  return row ?? null;
}

function imageUrl(origin, row, kind) {
  const v = kind === "avatar" ? row.avatar_v : row.banner_v;
  if (v > 0) return `${origin}/api/profiles/img/${row.id}/${kind}?v=${v}`;
  return kind === "avatar" ? (row.google_photo || "") : "";
}

async function counts(env, id) {
  const followers = await env.DB.prepare("SELECT COUNT(*) AS n FROM follows WHERE followee = ?1").bind(id).first();
  const following = await env.DB.prepare("SELECT COUNT(*) AS n FROM follows WHERE follower = ?1").bind(id).first();
  return { followers: followers?.n ?? 0, following: following?.n ?? 0 };
}

/** A profile as anyone may see it, with whether [viewer] follows it. */
async function publicView(env, origin, row, viewer) {
  const lists = await env.DB.prepare(
    "SELECT playlist_id, title, cover, tracks FROM public_playlists WHERE profile_id = ?1 ORDER BY updated_at DESC",
  ).bind(row.id).all();
  const view = {
    id: row.id,
    handle: row.handle,
    name: row.name,
    bio: row.bio,
    avatar: imageUrl(origin, row, "avatar"),
    banner: imageUrl(origin, row, "banner"),
    ...(await counts(env, row.id)),
    playlists: (lists.results ?? []).map((p) => ({
      id: p.playlist_id, title: p.title, cover: coverOf(p), count: JSON.parse(p.tracks).length,
    })),
  };
  const np = await env.DB.prepare("SELECT track, updated_at FROM now_playing WHERE profile_id = ?1").bind(row.id).first();
  if (np && now(env) - np.updated_at <= 15 * 60) view.now_playing = JSON.parse(np.track);
  if (viewer) {
    view.you = viewer.id === row.id;
    const f = await env.DB.prepare("SELECT 1 AS x FROM follows WHERE follower = ?1 AND followee = ?2").bind(viewer.id, row.id).first();
    view.following_them = !!f;
  }
  return view;
}

const summary = (origin, row) => ({ handle: row.handle, name: row.name, avatar: imageUrl(origin, row, "avatar") });

async function signIn(request, env, origin) {
  const req = await readJson(request);
  if (!only(req, ["google"]) || typeof req.google !== "string" || req.google.length < 20 || req.google.length > 4096) {
    return fail(422, "Google token required");
  }
  const user = await googleAccount(req.google, env);
  if (!user) return fail(401, "Google refused the token");
  let row = await env.DB.prepare("SELECT * FROM profiles WHERE google_id = ?1").bind(user.permissionId).first();
  if (!row) {
    const id = secret().slice(0, 24);
    const name = typeof user.displayName === "string" ? user.displayName.slice(0, 50) : "";
    const photo = typeof user.photoLink === "string" && user.photoLink.startsWith("https://") ? user.photoLink : "";
    await env.DB.prepare("INSERT INTO profiles (id, google_id, name, google_photo, created_at) VALUES (?1, ?2, ?3, ?4, ?5)")
      .bind(id, user.permissionId, name, photo, now(env)).run();
    row = await env.DB.prepare("SELECT * FROM profiles WHERE id = ?1").bind(id).first();
  }
  const token = secret();
  await env.DB.prepare("INSERT INTO profile_sessions (token_hash, profile_id, created_at) VALUES (?1, ?2, ?3)")
    .bind(await digest(token), row.id, now(env)).run();
  return reply(200, { session: token, profile: await publicView(env, origin, row, row) });
}

async function updateMe(request, env, origin, me) {
  const req = await readJson(request);
  if (!only(req, ["handle", "name", "bio"])) return fail(400, "Invalid request");
  const handle = req.handle === undefined ? me.handle : String(req.handle).trim().toLowerCase().replace(/^@/, "");
  const name = req.name === undefined ? me.name : String(req.name).trim();
  const bio = req.bio === undefined ? me.bio : String(req.bio).trim();
  if (handle === null || !HANDLE.test(handle) || RESERVED.has(handle)) return fail(422, "Invalid handle");
  if (!clean(name, 150) || name.length > 50 || !clean(bio, 600) || bio.length > 160) return fail(422, "Invalid name or bio");
  if (handle !== me.handle) {
    const taken = await env.DB.prepare("SELECT 1 AS x FROM profiles WHERE handle = ?1").bind(handle).first();
    if (taken) return fail(409, "Handle taken");
  }
  await env.DB.prepare("UPDATE profiles SET handle = ?1, name = ?2, bio = ?3 WHERE id = ?4").bind(handle, name, bio, me.id).run();
  const row = await env.DB.prepare("SELECT * FROM profiles WHERE id = ?1").bind(me.id).first();
  return reply(200, await publicView(env, origin, row, row));
}

async function setImage(request, env, origin, me, kind) {
  const req = await readJson(request);
  if (!only(req, ["image"])) return fail(400, "Invalid request");
  const column = kind === "avatar" ? "avatar_v" : "banner_v";
  if (req.image === "" || req.image === undefined) {
    await env.DB.prepare("DELETE FROM profile_images WHERE profile_id = ?1 AND kind = ?2").bind(me.id, kind).run();
    await env.DB.prepare(`UPDATE profiles SET ${column} = 0 WHERE id = ?1`).bind(me.id).run();
  } else {
    if (typeof req.image !== "string" || !validCover(req.image)) return fail(422, "Invalid image");
    const comma = req.image.indexOf(",");
    const mime = req.image.slice(5, req.image.indexOf(";"));
    await env.DB.prepare(
      "INSERT INTO profile_images (profile_id, kind, mime, data) VALUES (?1, ?2, ?3, ?4) " +
        "ON CONFLICT(profile_id, kind) DO UPDATE SET mime = excluded.mime, data = excluded.data",
    ).bind(me.id, kind, mime, req.image.slice(comma + 1)).run();
    await env.DB.prepare(`UPDATE profiles SET ${column} = ${column} + 1 WHERE id = ?1`).bind(me.id).run();
  }
  const row = await env.DB.prepare("SELECT * FROM profiles WHERE id = ?1").bind(me.id).first();
  return reply(200, await publicView(env, origin, row, row));
}

async function image(env, id, kind) {
  const row = await env.DB.prepare("SELECT mime, data FROM profile_images WHERE profile_id = ?1 AND kind = ?2").bind(id, kind).first();
  if (!row) return fail(404, "Not found");
  const bytes = Uint8Array.from(atob(row.data), (c) => c.charCodeAt(0));
  return new Response(bytes, {
    headers: {
      "Content-Type": row.mime,
      // The URL carries the version, so a new picture is a new address.
      "Cache-Control": "public, max-age=31536000, immutable",
      "X-Content-Type-Options": "nosniff",
    },
  });
}

function validPublicTrack(t) {
  return only(t, ["id", "title", "artist", "artwork"]) && typeof t.id === "string" && /^[A-Za-z0-9_-]{11}$/.test(t.id) &&
    typeof t.title === "string" && t.title.trim() !== "" && clean(t.title, 500) &&
    (t.artist === undefined || clean(t.artist, 500)) &&
    (t.artwork === undefined || t.artwork === "" || (typeof t.artwork === "string" && t.artwork.startsWith("https://") && t.artwork.length < 2048));
}

async function publish(request, env, origin, me, playlistId) {
  if (!/^[A-Za-z0-9_-]{1,80}$/.test(playlistId)) return fail(422, "Invalid playlist id");
  const req = await readJson(request);
  if (!only(req, ["title", "cover", "tracks", "image"]) || typeof req.title !== "string" || req.title.trim() === "" ||
      !clean(req.title, 300) || !Array.isArray(req.tracks) || req.tracks.length > MAX_TRACKS ||
      !req.tracks.every(validPublicTrack) ||
      (req.cover !== undefined && req.cover !== "" && (typeof req.cover !== "string" || !req.cover.startsWith("https://") || req.cover.length > 2048))) {
    return fail(422, "Invalid playlist");
  }
  // A cover picked from the phone's gallery comes as the picture itself, kept
  // here and served from a versioned address like the profile's own photos.
  let cover = req.cover ?? "";
  const kind = "pl:" + playlistId;
  if (req.image !== undefined && req.image !== "") {
    if (typeof req.image !== "string" || !validCover(req.image)) return fail(422, "Invalid image");
    const comma = req.image.indexOf(",");
    const mime = req.image.slice(5, req.image.indexOf(";"));
    await env.DB.prepare(
      "INSERT INTO profile_images (profile_id, kind, mime, data) VALUES (?1, ?2, ?3, ?4) " +
        "ON CONFLICT(profile_id, kind) DO UPDATE SET mime = excluded.mime, data = excluded.data",
    ).bind(me.id, kind, mime, req.image.slice(comma + 1)).run();
    cover = `${origin}/api/profiles/img/${me.id}/pl/${playlistId}?v=${(await digest(req.image)).slice(0, 12)}`;
  } else {
    await env.DB.prepare("DELETE FROM profile_images WHERE profile_id = ?1 AND kind = ?2").bind(me.id, kind).run();
  }
  const existing = await env.DB.prepare("SELECT COUNT(*) AS n FROM public_playlists WHERE profile_id = ?1 AND playlist_id != ?2")
    .bind(me.id, playlistId).first();
  if ((existing?.n ?? 0) >= MAX_PUBLIC_PLAYLISTS) return fail(409, "Too many public playlists");
  await env.DB.prepare(
    "INSERT INTO public_playlists (profile_id, playlist_id, title, cover, tracks, updated_at) VALUES (?1, ?2, ?3, ?4, ?5, ?6) " +
      "ON CONFLICT(profile_id, playlist_id) DO UPDATE SET title = excluded.title, cover = excluded.cover, " +
      "tracks = excluded.tracks, updated_at = excluded.updated_at",
  ).bind(me.id, playlistId, req.title.trim(), cover, JSON.stringify(req.tracks), now(env)).run();
  return reply(200, { ok: true });
}

async function byHandle(env, handle) {
  const h = String(handle).toLowerCase();
  if (!HANDLE.test(h)) return null;
  return await env.DB.prepare("SELECT * FROM profiles WHERE handle = ?1").bind(h).first();
}

async function people(env, origin, sql, id) {
  const rows = await env.DB.prepare(sql).bind(id, PAGE).all();
  return reply(200, { people: (rows.results ?? []).map((r) => summary(origin, r)) });
}

/** Routes /api/profiles/*, with CORS for the web player (see service.js). */
export async function handleProfiles(request, env) {
  // A preflight never touches the database or the rate limit.
  const pre = preflight(request);
  if (pre) return pre;
  return withCors(request, await handleProfilesRoutes(request, env));
}

/** The routes themselves; the wrapper above adds the CORS headers. */
async function handleProfilesRoutes(request, env) {
  const url = new URL(request.url);
  const origin = url.origin;
  const path = url.pathname.replace(/\/+$/, "");
  const method = request.method;
  try {
    if (!env.DB) return fail(503, "Storage unavailable");
    let m = path.match(/^\/api\/profiles\/img\/([a-f0-9]{24})\/(avatar|banner|pl\/[A-Za-z0-9_-]{1,80})$/);
    // Pictures are fetched by every list that shows a face: not counted.
    if (m && method === "GET") return await image(env, m[1], m[2].replace("/", ":"));
    if (await limited(request, env)) {
      const r = fail(429, "Rate limit exceeded");
      r.headers.set("Retry-After", "60");
      return r;
    }
    if (path === "/api/profiles/session" && method === "POST") return await signIn(request, env, origin);
    const me = await session(request, env);
    const social = await handleSocial({
      request, env, url, path, method, me, byHandle, summary: (row) => summary(origin, row),
    });
    if (social) return social;

    if (path === "/api/profiles/search" && method === "GET") {
      const q = (url.searchParams.get("q") ?? "").trim().toLowerCase().replace(/^@/, "").slice(0, 30);
      if (q.length < 2) return reply(200, { people: [] });
      const like = q.replace(/[%_\\]/g, (c) => "\\" + c);
      const rows = await env.DB.prepare(
        "SELECT * FROM profiles WHERE handle IS NOT NULL AND (handle LIKE ?1 ESCAPE '\\' OR lower(name) LIKE ?2 ESCAPE '\\') LIMIT 20",
      ).bind(like + "%", "%" + like + "%").all();
      return reply(200, { people: (rows.results ?? []).map((r) => summary(origin, r)) });
    }

    if (path === "/api/profiles/me") {
      if (!me) return fail(401, "Sign in");
      if (method === "GET") return reply(200, await publicView(env, origin, me, me));
      if (method === "PUT") return await updateMe(request, env, origin, me);
      if (method === "DELETE") {
        for (const sql of [
          "DELETE FROM profile_sessions WHERE profile_id = ?1", "DELETE FROM profile_images WHERE profile_id = ?1",
          "DELETE FROM public_playlists WHERE profile_id = ?1", "DELETE FROM follows WHERE follower = ?1 OR followee = ?1",
          ...SOCIAL_CLEANUP, "DELETE FROM profiles WHERE id = ?1",
        ]) await env.DB.prepare(sql).bind(me.id).run();
        return reply(200, { ok: true });
      }
    }
    if (path === "/api/profiles/session" && method === "DELETE") {
      const token = (request.headers.get("Authorization") ?? "").slice(7);
      await env.DB.prepare("DELETE FROM profile_sessions WHERE token_hash = ?1").bind(await digest(token)).run();
      return reply(200, { ok: true });
    }
    m = path.match(/^\/api\/profiles\/me\/(avatar|banner)$/);
    if (m && method === "PUT") return me ? await setImage(request, env, origin, me, m[1]) : fail(401, "Sign in");
    m = path.match(/^\/api\/profiles\/me\/playlists\/([^/]+)$/);
    if (m) {
      if (!me) return fail(401, "Sign in");
      if (method === "PUT") return await publish(request, env, origin, me, decodeURIComponent(m[1]));
      if (method === "DELETE") {
        await env.DB.prepare("DELETE FROM public_playlists WHERE profile_id = ?1 AND playlist_id = ?2").bind(me.id, decodeURIComponent(m[1])).run();
        await env.DB.prepare("DELETE FROM profile_images WHERE profile_id = ?1 AND kind = ?2").bind(me.id, "pl:" + decodeURIComponent(m[1])).run();
        return reply(200, { ok: true });
      }
    }

    m = path.match(/^\/api\/profiles\/@([^/]+)(\/follow|\/followers|\/following|\/playlists\/[^/]+)?$/);
    if (m) {
      const row = await byHandle(env, decodeURIComponent(m[1]));
      if (!row) return fail(404, "Profile not found");
      const rest = m[2] ?? "";
      if (rest === "" && method === "GET") return reply(200, await publicView(env, origin, row, me));
      if (rest === "/follow") {
        if (!me) return fail(401, "Sign in");
        if (me.id === row.id) return fail(422, "That's you");
        if (method === "POST") {
          const r = await env.DB.prepare("INSERT OR IGNORE INTO follows (follower, followee, created_at) VALUES (?1, ?2, ?3)")
            .bind(me.id, row.id, now(env)).run();
          if ((r?.meta?.changes ?? 0) > 0) await followed(env, me.id, row.id);
        } else if (method === "DELETE") {
          await env.DB.prepare("DELETE FROM follows WHERE follower = ?1 AND followee = ?2").bind(me.id, row.id).run();
        } else return fail(404, "Not found");
        return reply(200, await publicView(env, origin, row, me));
      }
      if (rest === "/followers" && method === "GET") {
        return await people(env, origin,
          "SELECT p.* FROM follows f JOIN profiles p ON p.id = f.follower WHERE f.followee = ?1 AND p.handle IS NOT NULL ORDER BY f.created_at DESC LIMIT ?2", row.id);
      }
      if (rest === "/following" && method === "GET") {
        return await people(env, origin,
          "SELECT p.* FROM follows f JOIN profiles p ON p.id = f.followee WHERE f.follower = ?1 AND p.handle IS NOT NULL ORDER BY f.created_at DESC LIMIT ?2", row.id);
      }
      if (rest.startsWith("/playlists/") && method === "GET") {
        const p = await env.DB.prepare("SELECT * FROM public_playlists WHERE profile_id = ?1 AND playlist_id = ?2")
          .bind(row.id, decodeURIComponent(rest.slice(11))).first();
        if (!p) return fail(404, "Playlist not found");
        return reply(200, { id: p.playlist_id, title: p.title, cover: coverOf(p), tracks: JSON.parse(p.tracks), owner: summary(origin, row) });
      }
    }
    return fail(404, "Not found");
  } catch {
    return fail(503, "Storage unavailable");
  }
}
