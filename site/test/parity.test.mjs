// The JavaScript port must agree with the Go reference on every fixture case
// (written by backend/souls/parity_test.go).
import { test } from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { compare } from "../lib/match.js";

const cases = JSON.parse(readFileSync(new URL("./parity.json", import.meta.url), "utf8"));

// Go omits empty artwork and keeps weight 0; normalise both sides the same way.
const norm = (v) => JSON.parse(JSON.stringify(v, (k, x) => (k === "artwork" && !x ? undefined : x)));

test("JS matching equals Go on every fixture case", () => {
  assert.ok(cases.length > 0);
  cases.forEach((c, i) => {
    const got = compare(c.first, c.second);
    assert.deepEqual(norm(got), norm(c.want), `case ${i}`);
  });
});
