// End-to-end checks of the collaborative playlists API (lib/groups.js) over
// node:sqlite, with the production schema.
import { test } from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { DatabaseSync } from "node:sqlite";
import { handleGroups } from "../lib/groups.js";

function d1() {
  const db = new DatabaseSync(":memory:");
  db.exec(readFileSync(new URL("../schema.sql", import.meta.url), "utf8"));
  const statement = (sql, params = []) => ({
    bind: (...p) => statement(sql, p),
    first: async () => db.prepare(sql).get(...params) ?? null,
    run: async () => ({ meta: { changes: Number(db.prepare(sql).run(...params).changes) } }),
  });
  return { prepare: (sql) => statement(sql) };
}

const env = () => ({ DB: d1(), NOW: () => 1_800_000_000 });

async function call(e, method, path, body, token, ip = "1.1.1.1") {
  const headers = { "CF-Connecting-IP": ip };
  if (body !== undefined) headers["Content-Type"] = "application/json";
  if (token) headers.Authorization = "Bearer " + token;
  const res = await handleGroups(
    new Request("https://lyner.pages.dev" + path, { method, headers, body: body === undefined ? undefined : JSON.stringify(body) }),
    e,
  );
  return { status: res.status, body: await res.json() };
}

const song = (id) => ({ id, title: "Song " + id, artist: "A", artwork: "", weight: 0, source: "added" });

test("create, join, add songs credited to whoever added them", async () => {
  const e = env();
  assert.equal((await call(e, "POST", "/api/groups", { title: "", member: { name: "Ana" } })).status, 422);
  const a = await call(e, "POST", "/api/groups", { title: "Rolê", member: { name: "Ana", avatar: "https://x/a" } });
  assert.equal(a.status, 201);
  const id = a.body.view.id;
  assert.equal(a.body.view.you, 0);
  const b = await call(e, "POST", "/api/groups/join", { invite: a.body.invite, member: { name: "Bia" } });
  assert.equal(b.status, 201);
  assert.equal(b.body.view.you, 1);
  assert.equal(b.body.invite, a.body.invite);
  const c = await call(e, "POST", "/api/groups/join", { invite: a.body.invite, member: { name: "Cy" } });
  assert.equal(c.body.view.members.length, 3);

  let view = (await call(e, "GET", "/api/groups/" + id, undefined, a.body.token)).body;
  let r = await call(e, "PUT", `/api/groups/${id}/playlist`, { title: "Rolê", tracks: [song("s1")], revision: view.playlist.revision }, a.body.token);
  assert.equal(r.status, 200);
  assert.equal(r.body.playlist.tracks[0].by, 0);
  r = await call(e, "PUT", `/api/groups/${id}/playlist`, { title: "Rolê", tracks: [...r.body.playlist.tracks, song("s2")], revision: r.body.playlist.revision }, b.body.token);
  assert.equal(r.status, 200);
  assert.deepEqual(r.body.playlist.tracks.map((t) => t.by), [0, 1]);
  // A stale save is refused, not merged over.
  const stale = await call(e, "PUT", `/api/groups/${id}/playlist`, { title: "X", tracks: [], revision: 1 }, c.body.token);
  assert.equal(stale.status, 409);
  assert.equal((await call(e, "GET", "/api/groups/" + id, undefined, "f".repeat(64))).status, 404);
});

test("photos, leaving and the ten-member cap", async () => {
  const e = env();
  const a = await call(e, "POST", "/api/groups", { title: "T", member: { name: "Ana" } });
  const id = a.body.view.id;
  const set = await call(e, "PUT", `/api/groups/${id}/me`, { name: "Ana", avatar: "https://x/ana" }, a.body.token);
  assert.equal(set.body.members[0].avatar, "https://x/ana");
  assert.equal((await call(e, "PUT", `/api/groups/${id}/me`, { name: "Ana", avatar: "http://x" }, a.body.token)).status, 422);
  const joined = [];
  for (let i = 0; i < 9; i++) joined.push(await call(e, "POST", "/api/groups/join", { invite: a.body.invite, member: { name: "M" + i } }));
  assert.ok(joined.every((j) => j.status === 201));
  assert.equal((await call(e, "POST", "/api/groups/join", { invite: a.body.invite, member: { name: "Full" } })).status, 409);
  assert.equal((await call(e, "DELETE", "/api/groups/" + id, undefined, a.body.token)).status, 200);
  assert.equal((await call(e, "GET", "/api/groups/" + id, undefined, a.body.token)).status, 404);
  const seen = await call(e, "GET", "/api/groups/" + id, undefined, joined[0].body.token);
  assert.equal(seen.body.members[0].left, true);
  for (const j of joined) await call(e, "DELETE", "/api/groups/" + id, undefined, j.body.token);
  assert.equal((await call(e, "POST", "/api/groups/join", { invite: a.body.invite, member: { name: "Late" } })).status, 404);
});
