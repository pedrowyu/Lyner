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
-- Collaborative playlists (lib/groups.js). tokens is a JSON array of SHA-256
-- digests, one per member slot, "" once that member has left.
CREATE TABLE IF NOT EXISTS groups (
  id TEXT PRIMARY KEY,
  view TEXT NOT NULL,
  tokens TEXT NOT NULL,
  invite_hash TEXT NOT NULL,
  revision INTEGER NOT NULL DEFAULT 1
);
CREATE INDEX IF NOT EXISTS groups_invite ON groups (invite_hash);
