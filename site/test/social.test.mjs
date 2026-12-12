// Friends listening now, playlist follows, invitations by @, notifications
// and messages (lib/social.js through lib/profiles.js), over node:sqlite.
import { test } from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { DatabaseSync } from "node:sqlite";
import { handleProfiles } from "../lib/profiles.js";

function d1() {
  const db = new DatabaseSync(":memory:");
  db.exec(readFileSync(new URL("../schema.sql", import.meta.url), "utf8"));
  const statement = (sql, params = []) => ({
    bind: (...p) => statement(sql, p),
    first: async () => db.prepare(sql).get(...params) ?? null,
    all: async () => ({ results: db.prepare(sql).all(...params) }),
    run: async () => ({ meta: { changes: Number(db.prepare(sql).run(...params).changes) } }),
  });
  return { prepare: (sql) => statement(sql) };
}

const GOOGLE = {
  "token-ana-0000000000": { permissionId: "g-ana", displayName: "Ana" },
  "token-bia-0000000000": { permissionId: "g-bia", displayName: "Bia" },
  "token-cai-0000000000": { permissionId: "g-cai", displayName: "Caio" },
};
let clock = 1_800_000_000;
const env = () => ({ DB: d1(), NOW: () => clock, GOOGLE_ABOUT: async (t) => GOOGLE[t] ?? null });

async function call(e, method, path, body, token) {
  const headers = { "CF-Connecting-IP": "1.1.1." + Math.floor(Math.random() * 250) };
  if (body !== undefined) headers["Content-Type"] = "application/json";
  if (token) headers.Authorization = "Bearer " + token;
  const res = await handleProfiles(
    new Request("https://lyner.pages.dev" + path, { method, headers, body: body === undefined ? undefined : JSON.stringify(body) }), e,
  );
  return { status: res.status, body: await res.json() };
}

async function people(e) {
  const out = {};
  for (const [h, t] of [["ana", "token-ana-0000000000"], ["bia", "token-bia-0000000000"], ["caio", "token-cai-0000000000"]]) {
    out[h] = (await call(e, "POST", "/api/profiles/session", { google: t })).body.session;
    await call(e, "PUT", "/api/profiles/me", { handle: h }, out[h]);
  }
  return out;
}

const SONG = { id: "dQw4w9WgXcQ", title: "Song", artist: "X", artwork: "https://i.ytimg.com/x.jpg" };

test("friends show what they are playing now, and it goes stale", async () => {
  clock = 1_800_000_000;
  const e = env();
  const s = await people(e);
  await call(e, "POST", "/api/profiles/@bia/follow", undefined, s.ana);
  assert.equal((await call(e, "PUT", "/api/profiles/me/now-playing", { id: "bad" }, s.bia)).status, 422);
  assert.equal((await call(e, "PUT", "/api/profiles/me/now-playing", SONG, s.bia)).status, 200);
  let f = (await call(e, "GET", "/api/profiles/me/friends", undefined, s.ana)).body.friends;
  assert.equal(f.length, 1);
  assert.equal(f[0].handle, "bia");
  assert.equal(f[0].live, true);
  assert.equal(f[0].track.id, SONG.id);
  assert.equal((await call(e, "GET", "/api/profiles/@bia")).body.now_playing.title, "Song");
  // Caio isn't followed: not a friend of Ana's.
  await call(e, "PUT", "/api/profiles/me/now-playing", SONG, s.caio);
  assert.equal((await call(e, "GET", "/api/profiles/me/friends", undefined, s.ana)).body.friends.length, 1);
  clock += 20 * 60;
  f = (await call(e, "GET", "/api/profiles/me/friends", undefined, s.ana)).body.friends;
  assert.equal(f[0].live, false);
  assert.equal((await call(e, "GET", "/api/profiles/@bia")).body.now_playing, undefined);
  assert.equal((await call(e, "GET", "/api/profiles/me/friends")).status, 401);
});

test("follows, playlist follows and invitations become notifications", async () => {
  const e = env();
  const s = await people(e);
  await call(e, "POST", "/api/profiles/@ana/follow", undefined, s.bia);
  await call(e, "PUT", "/api/profiles/me/playlists/PLabc", { title: "Mix", tracks: [SONG] }, s.ana);
  assert.equal((await call(e, "POST", "/api/profiles/@ana/playlists/PLabc/follow", undefined, s.bia)).body.following, true);
  assert.equal((await call(e, "POST", "/api/profiles/@ana/playlists/nope/follow", undefined, s.bia)).status, 404);
  assert.equal((await call(e, "POST", "/api/profiles/@ana/playlists/PLabc/follow", undefined, s.ana)).status, 422);
  const followed = (await call(e, "GET", "/api/profiles/me/followed-playlists", undefined, s.bia)).body.playlists;
  assert.deepEqual(followed.map((p) => [p.owner.handle, p.id, p.count]), [["ana", "PLabc", 1]]);

  const link = "https://lyner.pages.dev/souls#" + "a".repeat(64);
  assert.equal((await call(e, "POST", "/api/profiles/@ana/invite", { link: "https://evil.example/souls#" + "a".repeat(64) }, s.bia)).status, 422);
  assert.equal((await call(e, "POST", "/api/profiles/@ana/invite", { link }, s.bia)).status, 200);

  const n = (await call(e, "GET", "/api/profiles/me/notifications", undefined, s.ana)).body;
  assert.equal(n.unread, 3);
  assert.deepEqual(n.notifications.map((x) => x.kind), ["souls_invite", "playlist_follow", "follow"]);
  assert.equal(n.notifications[0].data.link, link);
  assert.equal(n.notifications[0].actor.handle, "bia");
  await call(e, "POST", "/api/profiles/me/notifications", undefined, s.ana);
  assert.equal((await call(e, "GET", "/api/profiles/me/notifications", undefined, s.ana)).body.unread, 0);

  await call(e, "DELETE", "/api/profiles/@ana/playlists/PLabc/follow", undefined, s.bia);
  assert.deepEqual((await call(e, "GET", "/api/profiles/me/followed-playlists", undefined, s.bia)).body.playlists, []);
});

test("messages between people who follow each other one way or the other", async () => {
  const e = env();
  const s = await people(e);
  assert.equal((await call(e, "POST", "/api/profiles/me/chats/@bia", { text: "oi" }, s.ana)).status, 403);
  await call(e, "POST", "/api/profiles/@bia/follow", undefined, s.ana);
  assert.equal((await call(e, "POST", "/api/profiles/me/chats/@bia", { text: "" }, s.ana)).status, 422);
  assert.equal((await call(e, "POST", "/api/profiles/me/chats/@bia", { text: "x".repeat(1001) }, s.ana)).status, 422);
  const sent = await call(e, "POST", "/api/profiles/me/chats/@bia", { text: "oi", song: SONG }, s.ana);
  assert.equal(sent.status, 200);
  assert.equal(sent.body.mine, true);
  // Bia can answer though she doesn't follow Ana back.
  await call(e, "POST", "/api/profiles/me/chats/@ana", { playlist: { owner: "ana", id: "PLabc", title: "Mix" } }, s.bia);

  let chats = (await call(e, "GET", "/api/profiles/me/chats", undefined, s.ana)).body.chats;
  assert.equal(chats.length, 1);
  assert.equal(chats[0].with.handle, "bia");
  assert.equal(chats[0].unread, 1);
  assert.equal(chats[0].last.playlist.id, "PLabc");
  assert.equal((await call(e, "GET", "/api/profiles/me/notifications", undefined, s.ana)).body.unread_messages, 1);

  const thread = (await call(e, "GET", "/api/profiles/me/chats/@bia", undefined, s.ana)).body;
  assert.deepEqual(thread.messages.map((m) => m.mine), [true, false]);
  assert.equal(thread.messages[0].song.id, SONG.id);
  assert.equal((await call(e, "GET", "/api/profiles/me/chats", undefined, s.ana)).body.chats[0].unread, 0);
  const after = (await call(e, "GET", "/api/profiles/me/chats/@bia?after=" + thread.messages[0].id, undefined, s.ana)).body;
  assert.equal(after.messages.length, 1);

  // Only its sender deletes a message, and it goes for both.
  const bias = thread.messages[1].id;
  assert.equal((await call(e, "DELETE", "/api/profiles/me/chats/@bia/" + bias, undefined, s.ana)).status, 404);
  assert.equal((await call(e, "DELETE", "/api/profiles/me/chats/@ana/" + bias, undefined, s.bia)).status, 200);
  assert.equal((await call(e, "GET", "/api/profiles/me/chats/@bia", undefined, s.ana)).body.messages.length, 1);
  assert.equal((await call(e, "DELETE", "/api/profiles/me", undefined, s.bia)).status, 200);
  assert.deepEqual((await call(e, "GET", "/api/profiles/me/chats", undefined, s.ana)).body.chats, []);
});

test("a playlist's gallery picture is served from the profile", async () => {
  const e = env();
  const s = await people(e);
  const png = "data:image/png;base64," + Buffer.from(
    "89504e470d0a1a0a0000000d4948445200000001000000010806000000" + "1f15c4890000000d49444154789c6360000002000154a24f5d0000000049454e44ae426082", "hex",
  ).toString("base64");
  const r = await call(e, "PUT", "/api/profiles/me/playlists/souls-abc", { title: "Nós", tracks: [SONG], image: png }, s.ana);
  assert.equal(r.status, 200);
  const view = (await call(e, "GET", "/api/profiles/@ana")).body;
  const cover = view.playlists[0].cover;
  assert.match(cover, /\/api\/profiles\/img\/[a-f0-9]{24}\/pl\/souls-abc\?v=/);
  const res = await handleProfiles(new Request(cover), e);
  assert.equal(res.status, 200);
  assert.equal(res.headers.get("Content-Type"), "image/png");
  // Published again without it: back to the first song's artwork.
  await call(e, "PUT", "/api/profiles/me/playlists/souls-abc", { title: "Nós", tracks: [SONG] }, s.ana);
  assert.equal((await call(e, "GET", "/api/profiles/@ana")).body.playlists[0].cover, SONG.artwork);
});
