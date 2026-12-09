import { fetchPlaylist } from '@/data/music/api';
import type { Track } from '@/data/music/types';
import { profileRequest } from './client';
import type { PublicPlaylistDetail, PublicTrack } from './types';

/**
 * Managing the public playlists on a profile: which of my YouTube playlists
 * are public, with what cover and which songs. Everything here edits the
 * public copy the server keeps (site/lib/profiles.js `publish`) — the
 * YouTube playlist itself is never touched.
 *
 * Two quirks the client has to respect:
 * - The server's public id is the YouTube browse id without the `VL`
 *   prefix (Android's ProfileClient.publicId); the public view returns it.
 * - Publishing without an `image` deletes the stored custom cover, so
 *   re-publishing a playlist that has one must send the image back
 *   (fetched from its own URL — the API answers CORS for the player).
 */

/** A YouTube video id (11 base64-ish chars), as the server validates it. */
const VIDEO_ID = /^[A-Za-z0-9_-]{11}$/;

/** The server holds at most this many tracks per public playlist. */
export const MAX_PUBLIC_TRACKS = 200;

/** An artwork URL the server accepts, or '' when there is none. */
export function safeArtwork(url: string | null | undefined): string {
  return url && url.startsWith('https://') && url.length < 2048 ? url : '';
}

/**
 * The id a playlist is published under, mirroring Android's
 * ProfileClient.publicId: Souls/group ids keep their server id, YouTube
 * browse ids lose the `VL` prefix.
 */
export function publicId(browseId: string): string {
  if (browseId.startsWith('souls:') || browseId.startsWith('group:')) {
    const kind = browseId.startsWith('souls:') ? 'souls-' : 'group-';
    return kind + (browseId.split('|').at(-1) ?? '').slice(0, 48);
  }
  return browseId
    .replace(/^VL/, '')
    .replace(/[^A-Za-z0-9_-]/g, '')
    .slice(0, 80);
}

/** A YouTube track as the server stores it in a public playlist. */
export function toPublicTracks(tracks: Track[]): PublicTrack[] {
  const seen = new Set<string>();
  const out: PublicTrack[] = [];
  for (const track of tracks) {
    if (!VIDEO_ID.test(track.videoId) || seen.has(track.videoId)) continue;
    seen.add(track.videoId);
    out.push({
      id: track.videoId,
      title: track.title.trim().slice(0, 200) || '?',
      artist: track.artists
        .map((a) => a.name)
        .join(', ')
        .slice(0, 200),
      artwork: safeArtwork(track.thumbnail),
    });
    if (out.length >= MAX_PUBLIC_TRACKS) break;
  }
  return out;
}

/** A YouTube playlist's title, thumbnail and all of its tracks (at most 200). */
export async function loadYouTubePlaylist(id: string): Promise<{
  title: string;
  thumbnail: string | null;
  tracks: Track[];
}> {
  const { page, more } = await fetchPlaylist(id);
  const tracks = [...page.tracks];
  let next = more;
  while (next && tracks.length < MAX_PUBLIC_TRACKS) {
    const chunk = await next();
    tracks.push(...chunk.data);
    next = chunk.next;
  }
  return { title: page.title, thumbnail: page.thumbnail, tracks: tracks.slice(0, MAX_PUBLIC_TRACKS) };
}

/** The public copy of a playlist, with its tracks (the source of truth for editing). */
export async function getPublicPlaylist(
  handle: string,
  id: string,
  token?: string | null,
): Promise<PublicPlaylistDetail> {
  return profileRequest<PublicPlaylistDetail>(
    `/api/profiles/@${encodeURIComponent(handle)}/playlists/${encodeURIComponent(id)}`,
    { token },
  );
}

export interface PublishBody {
  id: string;
  title: string;
  /** The cover URL to store; '' lets the server fall back to the first track's artwork. */
  cover: string;
  tracks: PublicTrack[];
  /** A picked picture as a JPEG data URL, or '' to drop the custom cover. Omitted to leave it alone. */
  image?: string;
}

/** Makes a playlist public (or updates its public copy). */
export async function publishPlaylist(session: string, body: PublishBody): Promise<void> {
  await profileRequest(`/api/profiles/me/playlists/${encodeURIComponent(body.id)}`, {
    method: 'PUT',
    token: session,
    body: {
      title: body.title,
      cover: body.cover,
      tracks: body.tracks,
      ...(body.image !== undefined ? { image: body.image } : {}),
    },
  });
}

/** Takes a playlist off the profile. */
export async function unpublishPlaylist(session: string, id: string): Promise<void> {
  await profileRequest(`/api/profiles/me/playlists/${encodeURIComponent(id)}`, {
    method: 'DELETE',
    token: session,
  });
}

/**
 * The bytes behind a stored cover URL as a data URL, so re-publishing a
 * playlist that already has a custom cover can send the picture back and
 * the server does not drop it. The images endpoint answers CORS for the
 * player (site/lib/service.js `withCors`).
 */
export async function fetchCoverAsDataUrl(url: string): Promise<string> {
  const response = await fetch(url);
  if (!response.ok) throw new Error('Cover fetch failed');
  const blob = await response.blob();
  const buffer = new Uint8Array(await blob.arrayBuffer());
  let binary = '';
  for (const byte of buffer) binary += String.fromCharCode(byte);
  const mime = blob.type === 'image/png' ? 'image/png' : 'image/jpeg';
  return `data:${mime};base64,${btoa(binary)}`;
}
