/**
 * Lyner profile shapes, mirroring the Android app's ProfileClient and the
 * server's public view (site/lib/profiles.js). The profile server is the
 * Lyner site (lyner.pages.dev); the web player only ever talks to it over
 * https, and the Google access token is never stored — only the session
 * token the server hands back, as on the phone.
 */

/** A profile as anyone may see it (site/lib/profiles.js `publicView`). */
export interface ProfileView {
  id: string;
  handle: string | null;
  name: string;
  bio: string;
  avatar: string;
  banner: string;
  followers: number;
  following: number;
  playlists: PublicPlaylistSummary[];
  /** What they are playing now, when the server has a fresh report. */
  now_playing?: NowPlayingTrack;
  /** Only when the viewer is signed in. */
  you?: boolean;
  following_them?: boolean;
}

export interface PublicPlaylistSummary {
  id: string;
  title: string;
  cover: string;
  count: number;
}

/** One track in a public playlist, as the server stores it (site/lib/profiles.js `validPublicTrack`). */
export interface PublicTrack {
  id: string;
  title: string;
  artist: string;
  artwork: string;
}

/** A public playlist with its tracks, as GET /api/profiles/@:handle/playlists/:id returns it. */
export interface PublicPlaylistDetail {
  id: string;
  title: string;
  cover: string;
  tracks: PublicTrack[];
  owner: PersonSummary;
}

export interface NowPlayingTrack {
  id: string;
  title: string;
  artist: string;
  artwork: string;
}

/** One person in a list (search, followers, following). */
export interface PersonSummary {
  handle: string;
  name: string;
  avatar: string;
}

/** One Lyner profile signed in on this browser (Android's ProfileAccount). */
export interface ProfileAccount {
  session: string;
  id: string;
  handle: string | null;
  name: string;
  avatar: string;
}

/** An HTTP failure from the profile server, carrying the status for the UI. */
export class ProfileHttpError extends Error {
  readonly status: number;

  constructor(status: number, message?: string) {
    super(message ?? `Profile request failed (${status})`);
    this.name = 'ProfileHttpError';
    this.status = status;
  }
}
