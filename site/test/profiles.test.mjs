// End-to-end checks of the profiles API (lib/profiles.js) over node:sqlite,
// with Google's account lookup stood in for.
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
  "token-ana-0000000000": { permissionId: "g-ana", displayName: "Ana", photoLink: "https://lh3.googleusercontent.com/ana" },
  "token-bia-0000000000": { permissionId: "g-bia", displayName: "Bia" },
};
const env = () => ({ DB: d1(), NOW: () => 1_800_000_000, GOOGLE_ABOUT: async (t) => GOOGLE[t] ?? null });

async function call(e, method, path, body, token) {
  const headers = { "CF-Connecting-IP": "1.1.1.1" };
  if (body !== undefined) headers["Content-Type"] = "application/json";
  if (token) headers.Authorization = "Bearer " + token;
  const res = await handleProfiles(
    new Request("https://lyner.pages.dev" + path, { method, headers, body: body === undefined ? undefined : JSON.stringify(body) }),
    e,
  );
  const type = res.headers.get("Content-Type") ?? "";
  return { status: res.status, body: type.includes("json") ? await res.json() : await res.arrayBuffer(), type };
}

const PNG = "data:image/png;base64," + Buffer.from([
  0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a, 0, 0, 0, 13, 0x49, 0x48, 0x44, 0x52, 0, 0, 0, 2, 0, 0, 0, 2, 8, 6, 0, 0, 0,
]).toString("base64");

test("sign in with Google, claim a handle, edit, pictures", async () => {
  const e = env();
  assert.equal((await call(e, "POST", "/api/profiles/session", { google: "nope-nope-nope-nope-nope" })).status, 401);
  const a = await call(e, "POST", "/api/profiles/session", { google: "token-ana-0000000000" });
  assert.equal(a.status, 200);
  assert.equal(a.body.profile.handle, null);
  assert.equal(a.body.profile.name, "Ana");
  assert.equal(a.body.profile.avatar, "https://lh3.googleusercontent.com/ana");
  const s = a.body.session;
  // Signing in again is the same profile.
  const again = await call(e, "POST", "/api/profiles/session", { google: "token-ana-0000000000" });
  assert.equal(again.body.profile.id, a.body.profile.id);

  assert.equal((await call(e, "PUT", "/api/profiles/me", { handle: "A" }, s)).status, 422);
  assert.equal((await call(e, "PUT", "/api/profiles/me", { handle: "admin" }, s)).status, 422);
  const named = await call(e, "PUT", "/api/profiles/me", { handle: "@Ana.Music", bio: "oi" }, s);
  assert.equal(named.status, 200);
  assert.equal(named.body.handle, "ana.music");

  const b = await call(e, "POST", "/api/profiles/session", { google: "token-bia-0000000000" });
  assert.equal((await call(e, "PUT", "/api/profiles/me", { handle: "ana.music" }, b.body.session)).status, 409);

  const pic = await call(e, "PUT", "/api/profiles/me/avatar", { image: PNG }, s);
  assert.equal(pic.status, 200);
  assert.match(pic.body.avatar, /\/api\/profiles\/img\/[a-f0-9]{24}\/avatar\?v=1$/);
  const img = await call(e, "GET", new URL(pic.body.avatar).pathname);
  assert.equal(img.status, 200);
  assert.equal(img.type, "image/png");
  assert.equal((await call(e, "PUT", "/api/profiles/me/banner", { image: "data:image/gif;base64,AAAA" }, s)).status, 422);
  assert.equal((await call(e, "GET", "/api/profiles/me")).status, 401);
});

test("follow, counts, lists, public playlists, search and delete", async () => {
  const e = env();
  const a = (await call(e, "POST", "/api/profiles/session", { google: "token-ana-0000000000" })).body.session;
  const b = (await call(e, "POST", "/api/profiles/session", { google: "token-bia-0000000000" })).body.session;
  await call(e, "PUT", "/api/profiles/me", { handle: "ana" }, a);
  await call(e, "PUT", "/api/profiles/me", { handle: "bia", name: "Bia S" }, b);

  let ana = await call(e, "POST", "/api/profiles/@ana/follow", undefined, b);
  assert.equal(ana.status, 200);
  assert.equal(ana.body.followers, 1);
  assert.equal(ana.body.following_them, true);
  assert.equal((await call(e, "POST", "/api/profiles/@ana/follow", undefined, a)).status, 422);
  assert.deepEqual((await call(e, "GET", "/api/profiles/@ana/followers")).body.people.map((p) => p.handle), ["bia"]);
  assert.deepEqual((await call(e, "GET", "/api/profiles/@bia/following")).body.people.map((p) => p.handle), ["ana"]);
  ana = await call(e, "DELETE", "/api/profiles/@ana/follow", undefined, b);
  assert.equal(ana.body.followers, 0);

  const tracks = [{ id: "dQw4w9WgXcQ", title: "Song", artist: "X", artwork: "https://i.ytimg.com/x.jpg" }];
  assert.equal((await call(e, "PUT", "/api/profiles/me/playlists/PLabc", { title: "Mix", tracks: [{ id: "bad", title: "x" }] }, a)).status, 422);
  assert.equal((await call(e, "PUT", "/api/profiles/me/playlists/PLabc", { title: "Mix", cover: "https://i.ytimg.com/c.jpg", tracks }, a)).status, 200);
  const view = await call(e, "GET", "/api/profiles/@ana");
  assert.deepEqual(view.body.playlists, [{ id: "PLabc", title: "Mix", cover: "https://i.ytimg.com/c.jpg", count: 1 }]);
  const list = await call(e, "GET", "/api/profiles/@ana/playlists/PLabc");
  assert.equal(list.body.tracks[0].id, "dQw4w9WgXcQ");
  assert.equal((await call(e, "DELETE", "/api/profiles/me/playlists/PLabc", undefined, a)).status, 200);
  assert.deepEqual((await call(e, "GET", "/api/profiles/@ana")).body.playlists, []);

  assert.deepEqual((await call(e, "GET", "/api/profiles/search?q=bi")).body.people.map((p) => p.handle), ["bia"]);
  assert.deepEqual((await call(e, "GET", "/api/profiles/search?q=s")).body.people, []);

  assert.equal((await call(e, "DELETE", "/api/profiles/me", undefined, b)).status, 200);
  assert.equal((await call(e, "GET", "/api/profiles/@bia")).status, 404);
  assert.equal((await call(e, "GET", "/api/profiles/me", undefined, b)).status, 401);
});

test("CORS: the web player origin preflights and reads; other origins get nothing", async () => {
  const e = env();
  const origin = (o) => ({ Origin: o, "Access-Control-Request-Method": "POST", "Access-Control-Request-Headers": "content-type, authorization" });
  const pre = (o) => handleProfiles(
    new Request("https://lyner.pages.dev/api/profiles/session", { method: "OPTIONS", headers: origin(o) }), e);
  const player = await pre("https://lyner-web.pages.dev");
  assert.equal(player.status, 204);
  assert.equal(player.headers.get("Access-Control-Allow-Origin"), "https://lyner-web.pages.dev");
  assert.match(player.headers.get("Access-Control-Allow-Methods"), /POST/);
  assert.match(player.headers.get("Access-Control-Allow-Headers"), /Authorization/i);
  const local = await pre("http://localhost:5173");
  assert.equal(local.status, 204);
  assert.equal(local.headers.get("Access-Control-Allow-Origin"), "http://localhost:5173");
  // An arbitrary origin is not echoed and gets no preflight answer.
  const evil = await pre("https://evil.example");
  assert.notEqual(evil.status, 204);
  assert.equal(evil.headers.get("Access-Control-Allow-Origin"), null);
  // Real calls carry the header back only for allowed origins.
  const ok = await handleProfiles(
    new Request("https://lyner.pages.dev/api/profiles/search?q=zz", { headers: { Origin: "https://lyner-web.pages.dev" } }), e);
  assert.equal(ok.status, 200);
  assert.equal(ok.headers.get("Access-Control-Allow-Origin"), "https://lyner-web.pages.dev");
  assert.equal(ok.headers.get("Vary"), "Origin");
  const no = await handleProfiles(
    new Request("https://lyner.pages.dev/api/profiles/search?q=zz", { headers: { Origin: "https://evil.example" } }), e);
  assert.equal(no.status, 200);
  assert.equal(no.headers.get("Access-Control-Allow-Origin"), null);
});
