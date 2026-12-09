import type { LocaleDict } from '@/i18n';

/**
 * The library sections, signed in (prompt §5.3), in Apple's sidebar order
 * (report §1: Recently Added · Artists · Albums · Songs · Made for You). Each
 * is a YouTube Music library page; YouTube has no "recently added" view of its
 * own, so that slot is the listening history, which is what the clock means
 * there anyway.
 */
export const LIBRARY_SECTIONS = {
  recent: { title: 'Recently Played', browseId: 'FEmusic_history' },
  artists: { title: 'Artists', browseId: 'FEmusic_library_corpus_track_artists' },
  albums: { title: 'Albums', browseId: 'FEmusic_liked_albums' },
  songs: { title: 'Songs', browseId: 'FEmusic_liked_videos' },
  'made-for-you': { title: 'Made for You', browseId: 'FEmusic_mixed_for_you' },
  playlists: { title: 'All Playlists', browseId: 'FEmusic_liked_playlists' },
} as const;

export type LibrarySection = keyof typeof LIBRARY_SECTIONS;

export function isLibrarySection(value: string): value is LibrarySection {
  return Object.hasOwn(LIBRARY_SECTIONS, value);
}

const TITLE_KEYS: Record<LibrarySection, keyof LocaleDict['library']> = {
  recent: 'recent',
  artists: 'artists',
  albums: 'albums',
  songs: 'songs',
  'made-for-you': 'madeForYou',
  playlists: 'playlists',
};

/**
 * The section's display title in the active language. LIBRARY_SECTIONS.title
 * stays the English canonical name the data layer uses (fetchLibrary's page
 * title); everything the user sees goes through this.
 */
export function libraryTitle(section: LibrarySection, t: LocaleDict): string {
  return t.library[TITLE_KEYS[section]];
}

/** YouTube's "Liked Music" auto-playlist. */
export const LIKED_MUSIC_PLAYLIST = 'LM';
