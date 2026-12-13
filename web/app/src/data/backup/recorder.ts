/**
 * Turns the player's ticking into the numbers the backup keeps, mirroring
 * the phone's `ListeningRecorder` + `ListeningStats.record`.
 *
 * Why it samples rather than measures: a track skipped at 0:20 reports
 * twenty seconds it did play, a track seeked back over reports less than it
 * played, a track left paused for an hour reports the same as one played
 * through. So this is fed from a timer that only ticks while the player
 * says it is playing, and each tick contributes the *wall-clock* time since
 * the last one. Seeking cannot inflate it because position is never
 * consulted. Pausing cannot inflate it because no tick happens. The gap
 * either side of a pause is capped at [MAX_STEP_MS].
 *
 * Minutes and plays are different questions. Minutes accumulate
 * continuously. A *play* is counted once, when enough of the track has gone
 * by to call it listened to — the same half-or-four-minutes rule the
 * scrobbler uses, so the two never disagree about what a play is.
 *
 * Runs for the app's lifetime (AppShell). Best effort: nothing here touches
 * playback.
 */

import { usePlayer, type NowPlaying } from '@/state/player';
import type { Track } from '@/data/music/types';
import { recordIntoBucket, type PlayedTrack } from './buckets';
import { openOwnBucket, readOwnBucket, writeOwnBucket } from './store';
import { onPlayCounted } from './sync';

const SAMPLE_MS = 5_000;
/** What stops an hour on a background tab from arriving as an hour of listening. */
const MAX_STEP_MS = 8_000;
/** A track with no known length simply has to clear this to count as a play. */
const PLAY_FLOOR_MS = 30_000;
/** Half the track, but never more than four minutes. */
const PLAY_CEILING_MS = 4 * 60 * 1000;

const VIDEO_ID = /^[A-Za-z0-9_-]{11}$/;

/** How much of a track has to go by to count as a play. */
export function playThresholdMs(durationMs: number): number {
  if (durationMs > 0) return Math.max(PLAY_FLOOR_MS, Math.min(durationMs / 2, PLAY_CEILING_MS));
  return PLAY_FLOOR_MS;
}

function monthKey(at: Date): string {
  return `${at.getFullYear()}-${String(at.getMonth() + 1).padStart(2, '0')}`;
}

function playedTrack(track: Track | null, nowPlaying: NowPlaying): PlayedTrack | null {
  const videoId = track?.videoId ?? nowPlaying.videoId;
  if (!VIDEO_ID.test(videoId)) return null;
  const lead = track?.artists?.[0];
  return {
    id: videoId,
    title: track?.title ?? nowPlaying.title,
    artist: lead?.name ?? nowPlaying.artist,
    album: track?.album?.name ?? null,
    albumId: track?.album?.id ?? null,
    artistId: lead?.id ?? null,
    art: track?.thumbnail ?? nowPlaying.artworkUrl,
  };
}

export function startListeningRecorder(): () => void {
  let currentId: string | null = null;
  let lastSampleAt = 0;
  let playedThisTrack = 0;
  let playCounted = false;

  const flush = (track: PlayedTrack | null, stepMs: number, counts: boolean): void => {
    if (!track) return;
    if (stepMs <= 0 && !counts) return;
    try {
      const now = new Date();
      const bucket = readOwnBucket(monthKey(now)) ?? openOwnBucket(monthKey(now));
      recordIntoBucket(bucket, track, stepMs, counts, now);
      writeOwnBucket(bucket);
    } catch {
      // A month that can't be written is skipped, not retried into playback.
    }
  };

  const sample = (): void => {
    let state;
    try {
      state = usePlayer.getState();
    } catch {
      return;
    }
    const { nowPlaying, status, queue, index } = state;
    if (!nowPlaying || status !== 'playing') {
      // Pause or buffering: close the sampling clock, not the current listen.
      if (currentId) {
        lastSampleAt = 0;
      }
      return;
    }
    const entry = index >= 0 && index < queue.length ? queue[index]?.track ?? null : null;
    const track = playedTrack(entry, nowPlaying);
    if (!track) return;
    const now = Date.now();
    if (track.id !== currentId) {
      // A new track anchors the clock and contributes nothing yet.
      currentId = track.id;
      lastSampleAt = now;
      playedThisTrack = 0;
      playCounted = false;
      return;
    }
    if (lastSampleAt === 0) {
      // Resume anchors the clock without resetting this play's accumulated time.
      lastSampleAt = now;
      return;
    }
    const step = Math.max(0, Math.min(now - lastSampleAt, MAX_STEP_MS));
    lastSampleAt = now;
    if (step <= 0) return;
    playedThisTrack += step;

    const durationMs = Math.round(((entry?.durationSec ?? nowPlaying.durationSec) || 0) * 1000);
    const counts = !playCounted && playedThisTrack >= playThresholdMs(durationMs);
    if (counts) playCounted = true;

    flush(track, step, counts);
    if (counts) {
      // On disk before Drive is told, so the pending sync carries this play.
      onPlayCounted();
    }
  };

  const interval = setInterval(sample, SAMPLE_MS);
  const offPlayer = usePlayer.subscribe((state, before) => {
    // A new track, or playback stopped for good: forgetting the current
    // track is what makes the next tick anchor rather than contribute. A
    // pause only closes the clock (see sample): the play's accumulated
    // time survives a resume.
    const trackChanged = state.nowPlaying?.videoId !== before.nowPlaying?.videoId;
    const stopped = state.status !== before.status && (state.status === 'idle' || state.status === 'error');
    if (trackChanged || stopped) {
      currentId = null;
      lastSampleAt = 0;
      playedThisTrack = 0;
      playCounted = false;
    }
    sample();
  });

  return () => {
    clearInterval(interval);
    offPlayer();
  };
}
