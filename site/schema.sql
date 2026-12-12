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
-- Lyner profiles (lib/profiles.js). google_id is Drive's permissionId for the
-- account that signed in; sessions and images are keyed to the profile id.
CREATE TABLE IF NOT EXISTS profiles (
  id TEXT PRIMARY KEY,
  google_id TEXT NOT NULL UNIQUE,
  handle TEXT UNIQUE,
  name TEXT NOT NULL DEFAULT '',
  bio TEXT NOT NULL DEFAULT '',
  google_photo TEXT NOT NULL DEFAULT '',
  avatar_v INTEGER NOT NULL DEFAULT 0,
  banner_v INTEGER NOT NULL DEFAULT 0,
  created_at INTEGER NOT NULL
);
CREATE TABLE IF NOT EXISTS profile_sessions (
  token_hash TEXT PRIMARY KEY,
  profile_id TEXT NOT NULL,
  created_at INTEGER NOT NULL
);
CREATE INDEX IF NOT EXISTS profile_sessions_profile ON profile_sessions (profile_id);
CREATE TABLE IF NOT EXISTS profile_images (
  profile_id TEXT NOT NULL,
  kind TEXT NOT NULL,
  mime TEXT NOT NULL,
  data TEXT NOT NULL,
  PRIMARY KEY (profile_id, kind)
);
CREATE TABLE IF NOT EXISTS follows (
  follower TEXT NOT NULL,
  followee TEXT NOT NULL,
  created_at INTEGER NOT NULL,
  PRIMARY KEY (follower, followee)
);
CREATE INDEX IF NOT EXISTS follows_followee ON follows (followee);
CREATE TABLE IF NOT EXISTS public_playlists (
  profile_id TEXT NOT NULL,
  playlist_id TEXT NOT NULL,
  title TEXT NOT NULL,
  cover TEXT NOT NULL DEFAULT '',
  tracks TEXT NOT NULL,
  updated_at INTEGER NOT NULL,
  PRIMARY KEY (profile_id, playlist_id)
);

-- What a listener is playing, reported by the app while it plays (social.js).
CREATE TABLE IF NOT EXISTS now_playing (
  profile_id TEXT PRIMARY KEY,
  track TEXT NOT NULL,
  updated_at INTEGER NOT NULL
);
-- Someone else's public playlist a listener follows.
CREATE TABLE IF NOT EXISTS playlist_follows (
  profile_id TEXT NOT NULL,
  owner_id TEXT NOT NULL,
  playlist_id TEXT NOT NULL,
  created_at INTEGER NOT NULL,
  PRIMARY KEY (profile_id, owner_id, playlist_id)
);
CREATE TABLE IF NOT EXISTS notifications (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  profile_id TEXT NOT NULL,
  kind TEXT NOT NULL,
  actor_id TEXT NOT NULL,
  data TEXT NOT NULL DEFAULT '{}',
  read INTEGER NOT NULL DEFAULT 0,
  created_at INTEGER NOT NULL
);
CREATE INDEX IF NOT EXISTS notifications_profile ON notifications (profile_id, id);
CREATE TABLE IF NOT EXISTS messages (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  sender TEXT NOT NULL,
  recipient TEXT NOT NULL,
  body TEXT NOT NULL DEFAULT '',
  song TEXT,
  playlist TEXT,
  read INTEGER NOT NULL DEFAULT 0,
  created_at INTEGER NOT NULL
);
CREATE INDEX IF NOT EXISTS messages_sender ON messages (sender, recipient, id);
CREATE INDEX IF NOT EXISTS messages_recipient ON messages (recipient, sender, id);
