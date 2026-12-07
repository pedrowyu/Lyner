// End-to-end checks of the Souls API (lib/service.js) against a real SQLite
// database standing in for Cloudflare D1, using the production schema.
import { test } from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { DatabaseSync } from "node:sqlite";
import { handle } from "../lib/service.js";

/** The slice of the D1 API the service uses, over node:sqlite. */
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

function env(clock = { t: 1_800_000_000 }) {
  return { DB: d1(), NOW: () => clock.t, clock };
}

async function call(e, method, path, body, token, ip = "1.1.1.1") {
  const headers = { "CF-Connecting-IP": ip };
  if (body !== undefined) headers["Content-Type"] = "application/json";
  if (token) headers.Authorization = "Bearer " + token;
  const res = await handle(
    new Request("https://lyner.pages.dev" + path, { method, headers, body: body === undefined ? undefined : JSON.stringify(body) }),
    e,
  );
  return { status: res.status, body: await res.json() };
}

const profile = (name, ids) => ({
  name,
  tracks: ids.map((id, i) => ({ id, title: "Song " + id, artist: "Artist " + id, artwork: "", weight: 1000 - i })),
  artists: ids.map((id, i) => ({ name: "Artist " + id, artwork: "", weight: 500 - i })),
});

async function pair(e) {
  const a = await call(e, "POST", "/api/souls", { consent: true, profile: profile("Ana", ["s1", "s2", "a1"]) });
  assert.equal(a.status, 201);
  const b = await call(e, "POST", "/api/souls/accept", { consent: true, profile: profile("Bia", ["s1", "s2", "b1"]), invite: a.body.invite });
  assert.equal(b.status, 201);
  return { id: a.body.view.id, ta: a.body.token, tb: b.body.token, invite: a.body.invite, view: b.body.view };
}

test("health needs no storage and no quota", async () => {
  const r = await call({}, "GET", "/api/souls/health");
  assert.deepEqual(r, { status: 200, body: { ok: true } });
});

test("create requires consent and history", async () => {
  const e = env();
  assert.equal((await call(e, "POST", "/api/souls", { consent: false, profile: profile("A", ["x"]) })).status, 422);
  assert.equal((await call(e, "POST", "/api/souls", { consent: true, profile: profile("A", []) })).status, 422);
  assert.equal((await call(e, "POST", "/api/souls", { consent: true, profile: profile("A", ["x"]), extra: 1 })).status, 400);
});

test("invite flow, single use, both members see the same result", async () => {
  const e = env();
  const p = await pair(e);
  assert.deepEqual(p.view.members, ["Ana", "Bia"]);
  assert.ok(p.view.match.percent > 0);
  assert.equal(p.view.match.artist.name, "Artist s1");
  assert.equal(p.view.match.song.id, "s1");
  assert.equal(p.view.playlist.revision, 1);
  const again = await call(e, "POST", "/api/souls/accept", { consent: true, profile: profile("Cy", ["s1"]), invite: p.invite });
  assert.equal(again.status, 404);
  const ga = await call(e, "GET", "/api/souls/" + p.id, undefined, p.ta);
  const gb = await call(e, "GET", "/api/souls/" + p.id, undefined, p.tb);
  assert.equal(ga.status, 200);
  assert.equal(ga.body.you, 0);
  assert.equal(gb.body.you, 1);
  assert.deepEqual({ ...ga.body, you: 0 }, { ...gb.body, you: 0 });
  assert.equal((await call(e, "GET", "/api/souls/" + p.id, undefined, "f".repeat(64))).status, 404);
});

test("invites expire after 24 hours", async () => {
  const e = env();
  const a = await call(e, "POST", "/api/souls", { consent: true, profile: profile("Ana", ["s1"]) });
  e.clock.t += 24 * 3600;
  const b = await call(e, "POST", "/api/souls/accept", { consent: true, profile: profile("Bia", ["s1"]), invite: a.body.invite });
  assert.equal(b.status, 404);
});

test("simultaneous edits: the second save gets 409, never a silent overwrite", async () => {
  const e = env();
  const p = await pair(e);
  const base = p.view.playlist;
  const first = await call(e, "PUT", `/api/souls/${p.id}/playlist`, { ...base, title: "Nossa" }, p.ta);
  assert.equal(first.status, 200);
  assert.equal(first.body.playlist.revision, 2);
  const second = await call(e, "PUT", `/api/souls/${p.id}/playlist`, { ...base, title: "Minha" }, p.tb);
  assert.equal(second.status, 409);
  const rebased = await call(e, "PUT", `/api/souls/${p.id}/playlist`, { ...base, title: "Minha", revision: 2 }, p.tb);
  assert.equal(rebased.status, 200);
  assert.equal(rebased.body.playlist.title, "Minha");
});

test("edits validate tracks and covers", async () => {
  const e = env();
  const p = await pair(e);
  const base = p.view.playlist;
  const dup = { ...base, tracks: [base.tracks[0], base.tracks[0]] };
  assert.equal((await call(e, "PUT", `/api/souls/${p.id}/playlist`, dup, p.ta)).status, 422);
  const bad = { ...base, artwork: "data:image/png;base64,AAAA" };
  assert.equal((await call(e, "PUT", `/api/souls/${p.id}/playlist`, bad, p.ta)).status, 422);
  // A real 1x1 PNG is accepted.
  const png = "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg==";
  const ok = await call(e, "PUT", `/api/souls/${p.id}/playlist`, { ...base, artwork: "data:image/png;base64," + png }, p.ta);
  assert.equal(ok.status, 200);
});

test("either member can delete; then it is gone for both", async () => {
  const e = env();
  const p = await pair(e);
  assert.equal((await call(e, "DELETE", "/api/souls/" + p.id, undefined, p.tb)).status, 200);
  assert.equal((await call(e, "GET", "/api/souls/" + p.id, undefined, p.ta)).status, 404);
});

test("rate limit: 90 requests a minute per address", async () => {
  const e = env();
  let last;
  for (let i = 0; i < 91; i++) last = await call(e, "GET", "/api/souls/" + "a".repeat(64), undefined, "b".repeat(64), "9.9.9.9");
  assert.equal(last.status, 429);
  const other = await call(e, "GET", "/api/souls/" + "a".repeat(64), undefined, "b".repeat(64), "8.8.8.8");
  assert.equal(other.status, 404);
  e.clock.t += 60;
  const later = await call(e, "GET", "/api/souls/" + "a".repeat(64), undefined, "b".repeat(64), "9.9.9.9");
  assert.equal(later.status, 404);
});

test("photos: each member sets their own, and new songs are credited to who added them", async () => {
  const e = env();
  const a = await call(e, "POST", "/api/souls", { consent: true, profile: { ...profile("Ana", ["s1", "s2"]), avatar: "https://lh3.googleusercontent.com/ana" } });
  assert.equal(a.status, 201);
  assert.deepEqual(a.body.view.avatars, ["https://lh3.googleusercontent.com/ana"]);
  const b = await call(e, "POST", "/api/souls/accept", { consent: true, profile: profile("Bia", ["s1", "s2"]), invite: a.body.invite });
  assert.equal(b.status, 201);
  const id = a.body.view.id;
  assert.deepEqual(b.body.view.avatars, ["https://lh3.googleusercontent.com/ana", ""]);
  assert.equal((await call(e, "PUT", `/api/souls/${id}/me`, { avatar: "http://insecure/x" }, b.body.token)).status, 422);
  const set = await call(e, "PUT", `/api/souls/${id}/me`, { avatar: "https://lh3.googleusercontent.com/bia" }, b.body.token);
  assert.equal(set.status, 200);
  assert.deepEqual(set.body.avatars, ["https://lh3.googleusercontent.com/ana", "https://lh3.googleusercontent.com/bia"]);
  const base = set.body.playlist;
  const added = { id: "new1", title: "Nova", artist: "X" };
  const saved = await call(e, "PUT", `/api/souls/${id}/playlist`, { ...base, tracks: [...base.tracks, added] }, b.body.token);
  assert.equal(saved.status, 200);
  const last = saved.body.playlist.tracks.at(-1);
  assert.equal(last.source, "second");
  assert.deepEqual(saved.body.playlist.tracks.slice(0, -1).map((t) => t.source), base.tracks.map((t) => t.source));
  assert.equal(saved.body.playlist.revision, base.revision + 1);
});
