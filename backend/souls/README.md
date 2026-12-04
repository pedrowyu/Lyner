# Lyner Souls

Two listeners, one shared musical connection. Independent of Party.

## Product contract

- Create a private invite link; only the recipient who accepts the invite may join. No public search or matching with strangers.
- Each participant explicitly approves the listening profile used. Use up to 100 tracks and 100 artists with aggregate listening time as weights, not raw playback events, dates, hours or local paths.
- Show a compatibility score from 0 to 100, a shared song and a shared artist. If none exists, show an honest empty state. A lack of listening history is not a 0% match.
- The initial compatibility formula is 40% song overlap and 60% artist overlap, comparing normalized listening weights. The same recording is matched by catalog ID; listening on different days counts. Identical distributions are 100%; disjoint distributions are 0%.
- Build a mixed playlist of up to 50 tracks, including common tracks and discoveries from each person, deduplicated and interleaved. Each participant must explicitly authorize sharing the profile and playlist.
- The shared playlist needs a stable identity, synchronized edits from both members, editable title and custom photo, and the ability to leave/delete. A local playlist copy is not a shared playlist.

## Implementation status

This commit implements the comparison engine and its unit tests. It is not exposed to the network yet. The invite lifecycle, authenticated access, persistence, image upload, playlist editing/sync, Android screen and navigation must be implemented before activation. Keep profile data out of URLs and logs; use random single-use invitations, per-member credentials, expiry/revocation and consent before sending any profile. Do not change existing Party endpoints or deploy without validating the new module.
