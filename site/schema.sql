-- Souls storage (Cloudflare D1). Applied by .github/workflows/deploy-site.yml.
CREATE TABLE IF NOT EXISTS souls (
  id TEXT PRIMARY KEY,
  view TEXT NOT NULL,
  token0 TEXT NOT NULL,
  token1 TEXT NOT NULL DEFAULT '',
  invite_hash TEXT NOT NULL DEFAULT '',
  pending TEXT,
  expires_at INTEGER NOT NULL DEFAULT 0,
  revision INTEGER NOT NULL DEFAULT 0
);
CREATE INDEX IF NOT EXISTS souls_invite ON souls (invite_hash);
CREATE INDEX IF NOT EXISTS souls_pending ON souls (expires_at) WHERE pending IS NOT NULL;
CREATE TABLE IF NOT EXISTS rate (
  key TEXT PRIMARY KEY,
  slot INTEGER NOT NULL,
  count INTEGER NOT NULL
);
