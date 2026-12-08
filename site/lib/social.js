// What profiles do with each other: what friends are listening to now,
// following someone's public playlist, Souls and collaborative-playlist
// invitations sent to an @handle, notifications, and one-to-one messages.
//
// Everything here is behind a profile session (see profiles.js), and rides on
// the same tables: a "friend" is someone you follow.

import { clean, fail, now, only, readJson, reply } from "./service.js";

const NOW_PLAYING_FRESH = 15 * 60; // seconds a listening report stays "now"
const MAX_TEXT = 1000;
const PAGE = 100;
const ID = /^[A-Za-z0-9_-]{11}$/;
const HTTPS_ART = (v) => v === undefined || v === "" || (typeof v === "string" && v.startsWith("https://") && v.length < 2048);

function validSong(t) {
  return t && typeof t === "object" && only(t, ["id", "title", "artist", "artwork"]) &&
    typeof t.id === "string" && ID.test(t.id) && typeof t.title === "string" && t.title.trim() !== "" &&
    clean(t.title, 500) && (t.artist === undefined || clean(t.artist, 500)) && HTTPS_ART(t.artwork);
}

function validPlaylist(p) {
  return p && typeof p === "object" && only(p, ["owner", "id", "title", "cover"]) &&
    typeof p.owner === "string" && /^[a-z0-9_.]{3,20}$/.test(p.owner) &&
    typeof p.id === "string" && /^[A-Za-z0-9_-]{1,80}$/.test(p.id) &&
    typeof p.title === "string" && p.title.trim() !== "" && clean(p.title, 300) && HTTPS_ART(p.cover);
}

/** A Souls or collaborative-playlist invitation link, as the app makes them. */
function validInvite(link, origin) {
  if (typeof link !== "string" || link.length > 300) return null;
  let u;
  try { u = new URL(link); } catch { return null; }
  if (u.protocol !== "https:" || u.username || u.password || u.search) return null;
  if (u.origin !== origin) return null;
  if (!/^#[a-f0-9]{64}$/.test(u.hash)) return null;
  if (u.pathname === "/souls") return "souls";
  if (u.pathname === "/grupo") return "group";
  return null;
}

async function notify(env, profileId, kind, actorId, data) {
  if (profileId === actorId) return;
  await env.DB.prepare(
    "INSERT INTO notifications (profile_id, kind, actor_id, data, created_at) VALUES (?1, ?2, ?3, ?4, ?5)",
  ).bind(profileId, kind, actorId, JSON.stringify(data ?? {}), now(env)).run();
  // Keep the newest 200 per listener.
  await env.DB.prepare(
    "DELETE FROM notifications WHERE profile_id = ?1 AND id NOT IN " +
      "(SELECT id FROM notifications WHERE profile_id = ?1 ORDER BY id DESC LIMIT 200)",
  ).bind(profileId).run();
}

async function friends(env, me, summary) {
  const rows = await env.DB.prepare(
    "SELECT p.*, n.track AS np_track, n.updated_at AS np_at FROM follows f JOIN profiles p ON p.id = f.followee " +
      "LEFT JOIN now_playing n ON n.profile_id = p.id WHERE f.follower = ?1 AND p.handle IS NOT NULL " +
      "ORDER BY COALESCE(n.updated_at, 0) DESC, f.created_at DESC LIMIT ?2",
  ).bind(me.id, PAGE).all();
  const t = now(env);
  return reply(200, {
    friends: (rows.results ?? []).map((r) => {
      const track = r.np_track ? JSON.parse(r.np_track) : null;
      return {
        ...summary(r),
        track,
        at: r.np_at ?? 0,
        live: !!track && t - (r.np_at ?? 0) <= NOW_PLAYING_FRESH,
      };
    }),
  });
}

async function mutual(env, a, b) {
  const row = await env.DB.prepare(
    "SELECT 1 AS x FROM follows WHERE (follower = ?1 AND followee = ?2) OR (follower = ?2 AND followee = ?1) LIMIT 1",
  ).bind(a, b).first();
  return !!row;
}

function messageView(r, me) {
  return {
    id: r.id,
    mine: r.sender === me.id,
    text: r.body,
    song: r.song ? JSON.parse(r.song) : null,
    playlist: r.playlist ? JSON.parse(r.playlist) : null,
    at: r.created_at,
  };
}

/**
 * Routes the social part of /api/profiles. Null when [path] is not one of
 * these, so profiles.js carries on with its own routes.
 */
export async function handleSocial({ request, env, url, path, method, me, summary, byHandle }) {
  if (path === "/api/profiles/me/now-playing" && method === "PUT") {
    if (!me) return fail(401, "Sign in");
    const req = await readJson(request);
    if (req && Object.keys(req).length === 0) {
      await env.DB.prepare("DELETE FROM now_playing WHERE profile_id = ?1").bind(me.id).run();
      return reply(200, { ok: true });
    }
    if (!validSong(req)) return fail(422, "Invalid track");
    await env.DB.prepare(
      "INSERT INTO now_playing (profile_id, track, updated_at) VALUES (?1, ?2, ?3) " +
        "ON CONFLICT(profile_id) DO UPDATE SET track = excluded.track, updated_at = excluded.updated_at",
    ).bind(me.id, JSON.stringify({ id: req.id, title: req.title, artist: req.artist ?? "", artwork: req.artwork ?? "" }), now(env)).run();
    return reply(200, { ok: true });
  }

  if (path === "/api/profiles/me/friends" && method === "GET") {
    if (!me) return fail(401, "Sign in");
    return await friends(env, me, summary);
  }

  if (path === "/api/profiles/me/notifications") {
    if (!me) return fail(401, "Sign in");
    if (method === "GET") {
      const rows = await env.DB.prepare(
        "SELECT n.*, p.handle, p.name, p.google_photo, p.avatar_v, p.id AS pid FROM notifications n " +
          "LEFT JOIN profiles p ON p.id = n.actor_id WHERE n.profile_id = ?1 ORDER BY n.id DESC LIMIT 50",
      ).bind(me.id).all();
      const unread = await env.DB.prepare("SELECT COUNT(*) AS n FROM notifications WHERE profile_id = ?1 AND read = 0").bind(me.id).first();
      const chats = await env.DB.prepare("SELECT COUNT(*) AS n FROM messages WHERE recipient = ?1 AND read = 0").bind(me.id).first();
      return reply(200, {
        unread: unread?.n ?? 0,
        unread_messages: chats?.n ?? 0,
        notifications: (rows.results ?? []).map((r) => ({
          id: r.id,
          kind: r.kind,
          read: !!r.read,
          at: r.created_at,
          data: JSON.parse(r.data || "{}"),
          actor: r.handle ? summary({ ...r, id: r.pid }) : null,
        })),
      });
    }
    if (method === "POST") {
      await env.DB.prepare("UPDATE notifications SET read = 1 WHERE profile_id = ?1").bind(me.id).run();
      return reply(200, { ok: true });
    }
  }

  if (path === "/api/profiles/me/followed-playlists" && method === "GET") {
    if (!me) return fail(401, "Sign in");
    const rows = await env.DB.prepare(
      "SELECT pp.*, p.handle, p.name, p.google_photo, p.avatar_v, p.banner_v, p.id AS pid FROM playlist_follows f " +
        "JOIN public_playlists pp ON pp.profile_id = f.owner_id AND pp.playlist_id = f.playlist_id " +
        "JOIN profiles p ON p.id = f.owner_id WHERE f.profile_id = ?1 ORDER BY f.created_at DESC LIMIT ?2",
    ).bind(me.id, PAGE).all();
    return reply(200, {
      playlists: (rows.results ?? []).map((r) => ({
        id: r.playlist_id, title: r.title, cover: r.cover || (JSON.parse(r.tracks).find((t) => t.artwork)?.artwork ?? ""), count: JSON.parse(r.tracks).length,
        owner: summary({ ...r, id: r.pid }),
      })),
    });
  }

  if (path === "/api/profiles/me/chats" && method === "GET") {
    if (!me) return fail(401, "Sign in");
    const rows = await env.DB.prepare(
      "SELECT m.*, CASE WHEN m.sender = ?1 THEN m.recipient ELSE m.sender END AS peer FROM messages m " +
        "WHERE m.id IN (SELECT MAX(id) FROM messages WHERE sender = ?1 OR recipient = ?1 " +
        "GROUP BY CASE WHEN sender = ?1 THEN recipient ELSE sender END) ORDER BY m.id DESC LIMIT ?2",
    ).bind(me.id, PAGE).all();
    const chats = [];
    for (const r of rows.results ?? []) {
      const peer = await env.DB.prepare("SELECT * FROM profiles WHERE id = ?1 AND handle IS NOT NULL").bind(r.peer).first();
      if (!peer) continue;
      const unread = await env.DB.prepare("SELECT COUNT(*) AS n FROM messages WHERE sender = ?1 AND recipient = ?2 AND read = 0")
        .bind(r.peer, me.id).first();
      chats.push({ with: summary(peer), last: messageView(r, me), unread: unread?.n ?? 0 });
    }
    return reply(200, { chats });
  }

  let m = path.match(/^\/api\/profiles\/me\/chats\/@([^/]+)$/);
  if (m) {
    if (!me) return fail(401, "Sign in");
    const peer = await byHandle(env, decodeURIComponent(m[1]));
    if (!peer) return fail(404, "Profile not found");
    if (peer.id === me.id) return fail(422, "That's you");
    if (method === "GET") {
      const after = Math.max(0, Number.parseInt(url.searchParams.get("after") ?? "0", 10) || 0);
      const rows = await env.DB.prepare(
        "SELECT * FROM (SELECT * FROM messages WHERE id > ?3 AND ((sender = ?1 AND recipient = ?2) OR (sender = ?2 AND recipient = ?1)) " +
          "ORDER BY id DESC LIMIT ?4) ORDER BY id ASC",
      ).bind(me.id, peer.id, after, PAGE).all();
      await env.DB.prepare("UPDATE messages SET read = 1 WHERE sender = ?1 AND recipient = ?2 AND read = 0").bind(peer.id, me.id).run();
      return reply(200, { with: summary(peer), can_send: await mutual(env, me.id, peer.id), messages: (rows.results ?? []).map((r) => messageView(r, me)) });
    }
    if (method === "POST") {
      if (!(await mutual(env, me.id, peer.id))) return fail(403, "Follow them first");
      const req = await readJson(request);
      if (!only(req, ["text", "song", "playlist"])) return fail(400, "Invalid request");
      const text = typeof req.text === "string" ? req.text.trim() : "";
      if (!clean(text, MAX_TEXT * 4) || text.length > MAX_TEXT) return fail(422, "Message too long");
      if (req.song !== undefined && !validSong(req.song)) return fail(422, "Invalid song");
      if (req.playlist !== undefined && !validPlaylist(req.playlist)) return fail(422, "Invalid playlist");
      if (text === "" && !req.song && !req.playlist) return fail(422, "Empty message");
      const res = await env.DB.prepare(
        "INSERT INTO messages (sender, recipient, body, song, playlist, created_at) VALUES (?1, ?2, ?3, ?4, ?5, ?6) RETURNING *",
      ).bind(me.id, peer.id, text, req.song ? JSON.stringify(req.song) : null, req.playlist ? JSON.stringify(req.playlist) : null, now(env)).first();
      return reply(200, messageView(res, me));
    }
  }

  // Deleting a message takes it away for both people: only its sender can.
  m = path.match(/^\/api\/profiles\/me\/chats\/@([^/]+)\/(\d+)$/);
  if (m && method === "DELETE") {
    if (!me) return fail(401, "Sign in");
    const res = await env.DB.prepare("DELETE FROM messages WHERE id = ?1 AND sender = ?2").bind(Number(m[2]), me.id).run();
    if ((res?.meta?.changes ?? 0) === 0) return fail(404, "Message not found");
    return reply(200, { ok: true });
  }

  m = path.match(/^\/api\/profiles\/@([^/]+)\/invite$/);
  if (m && method === "POST") {
    if (!me) return fail(401, "Sign in");
    const peer = await byHandle(env, decodeURIComponent(m[1]));
    if (!peer) return fail(404, "Profile not found");
    if (peer.id === me.id) return fail(422, "That's you");
    const req = await readJson(request);
    if (!only(req, ["link", "title"])) return fail(400, "Invalid request");
    const kind = validInvite(req.link, url.origin);
    if (!kind) return fail(422, "Invalid invitation");
    if (req.title !== undefined && (!clean(req.title, 300) || typeof req.title !== "string")) return fail(422, "Invalid title");
    await notify(env, peer.id, kind === "souls" ? "souls_invite" : "group_invite", me.id, { link: req.link, title: req.title ?? "" });
    return reply(200, { ok: true });
  }

  m = path.match(/^\/api\/profiles\/@([^/]+)\/playlists\/([^/]+)\/follow$/);
  if (m) {
    if (!me) return fail(401, "Sign in");
    const owner = await byHandle(env, decodeURIComponent(m[1]));
    if (!owner) return fail(404, "Profile not found");
    const playlistId = decodeURIComponent(m[2]);
    const p = await env.DB.prepare("SELECT title FROM public_playlists WHERE profile_id = ?1 AND playlist_id = ?2").bind(owner.id, playlistId).first();
    if (method === "POST") {
      if (!p) return fail(404, "Playlist not found");
      if (owner.id === me.id) return fail(422, "That's yours");
      const r = await env.DB.prepare(
        "INSERT OR IGNORE INTO playlist_follows (profile_id, owner_id, playlist_id, created_at) VALUES (?1, ?2, ?3, ?4)",
      ).bind(me.id, owner.id, playlistId, now(env)).run();
      if ((r?.meta?.changes ?? 0) > 0) await notify(env, owner.id, "playlist_follow", me.id, { playlist: playlistId, title: p.title });
      return reply(200, { following: true });
    }
    if (method === "DELETE") {
      await env.DB.prepare("DELETE FROM playlist_follows WHERE profile_id = ?1 AND owner_id = ?2 AND playlist_id = ?3")
        .bind(me.id, owner.id, playlistId).run();
      return reply(200, { following: false });
    }
    if (method === "GET") {
      const f = await env.DB.prepare("SELECT 1 AS x FROM playlist_follows WHERE profile_id = ?1 AND owner_id = ?2 AND playlist_id = ?3")
        .bind(me.id, owner.id, playlistId).first();
      return reply(200, { following: !!f });
    }
  }
  return null;
}

/** Called when [follower] starts following [followee]. */
export async function followed(env, follower, followee) {
  await notify(env, followee, "follow", follower, {});
}

/** Everything of a deleted profile's in these tables. */
export const SOCIAL_CLEANUP = [
  "DELETE FROM now_playing WHERE profile_id = ?1",
  "DELETE FROM notifications WHERE profile_id = ?1 OR actor_id = ?1",
  "DELETE FROM playlist_follows WHERE profile_id = ?1 OR owner_id = ?1",
  "DELETE FROM messages WHERE sender = ?1 OR recipient = ?1",
];
