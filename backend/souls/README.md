# Lyner Souls

A separate, opt-in two-person matching service. The Party server and its deployment are untouched.

## Start locally

From backend, create a private persistent directory, then run:

    SOULS_DATA_FILE=/path/to/private/souls.json go run ./cmd/souls

The default listener is 127.0.0.1:8091. Set SOULS_LISTEN to override it. Use a dedicated HTTPS reverse proxy and rate limits before exposing it publicly; do not point clients at an unverified service. Use one process per data file, a persistent volume, restricted filesystem permissions and encrypted storage. This is a bounded single-instance prototype, not a horizontally scalable database. Do not log authorization headers or request bodies. No automatic production deployment is configured.

## API

- GET /api/souls/health
- POST /api/souls: {"consent":true,"profile":{...}} returns view, token, invite
- POST /api/souls/accept: same payload plus invite; returns view and a different member token
- GET /api/souls/{id}: bearer token required
- PUT /api/souls/{id}/playlist: full Playlist including current revision; stale edits return 409
- DELETE /api/souls/{id}: either member can delete the connection for both

Invites are 256-bit random single-use secrets, expire after 24 hours, and travel in request bodies rather than API paths. Keep them in the fragment of a share link. Member tokens are separate, stored as hashes server-side and required for all subsequent operations. The pending aggregate profile is purged after acceptance or expiry; no raw playback events, timestamps or paths are accepted. Match results include public track metadata and names, never listening weights. Playlist cover accepts bounded JPEG/PNG data URLs; no server-side fetching. Authenticated clients should refresh periodically and use optimistic revision checks when editing. A device losing its credential cannot recover that membership yet.

## Status

Comparison engine and HTTP/persistence lifecycle implemented, with tests. Android UI, links, encrypted membership storage and playback integration require separate validation. Production host and deployment are not configured.