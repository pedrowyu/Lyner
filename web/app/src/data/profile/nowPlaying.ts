import { useEffect, useState } from 'react';
import { create } from 'zustand';
import { persist } from 'zustand/middleware';
import { usePlayer } from '@/state/player';
import { reportNowPlaying, type NowPlayingTrack } from './social';
import { useProfile } from './store';

/** A YouTube video id (11 base64-ish chars). */
const VIDEO_ID = /^[A-Za-z0-9_-]{11}$/;

// ---- Share what I'm listening to ----------------------------------------------

/**
 * Friends › "Show what I'm listening to": whether plays are reported to the
 * profile server. On by default, as on the phone.
 */
export const useShareListening = create<{ share: boolean; setShare: (on: boolean) => void }>()(
  persist((set) => ({ share: true, setShare: (share) => set({ share }) }), {
    name: 'lyner:share-listening',
    version: 1,
  }),
);

function currentSong(): NowPlayingTrack | null {
  const now = usePlayer.getState().nowPlaying;
  if (!now || !VIDEO_ID.test(now.videoId)) return null;
  return {
    id: now.videoId,
    title: now.title || '?',
    artist: now.artist,
    artwork: now.artworkUrl ?? '',
  };
}

/**
 * Reports what's playing so friends see it, mirroring the Android app's
 * LynerNowPlayingReporter: when a track is kept playing, it is reported
 * after 3 seconds (a skip through several songs reports only the one kept)
 * and then every 5 minutes so it stays "now". Best effort: nothing here
 * touches playback. Runs for the app's lifetime (AppShell).
 */
export function startNowPlayingReporting(): () => void {
  let reporting: { videoId: string; timeout: number; interval: number } | null = null;

  const stop = () => {
    if (!reporting) return;
    window.clearTimeout(reporting.timeout);
    window.clearInterval(reporting.interval);
    reporting = null;
  };

  const put = async (song: NowPlayingTrack | null) => {
    const account = useProfile.getState().account;
    if (!account) return;
    try {
      await reportNowPlaying(account.session, song);
    } catch {
      // Best effort: the next report tries again.
    }
  };

  const sample = () => {
    const { nowPlaying, status } = usePlayer.getState();
    const account = useProfile.getState().account;
    const share = useShareListening.getState().share;
    const videoId = nowPlaying?.videoId ?? null;
    if (!account || !share || !videoId || !VIDEO_ID.test(videoId) || status !== 'playing') {
      stop();
      return;
    }
    if (reporting?.videoId === videoId) return;
    stop();
    const timeout = window.setTimeout(() => void put(currentSong()), 3_000);
    const interval = window.setInterval(() => void put(currentSong()), 5 * 60_000);
    reporting = { videoId, timeout, interval };
  };

  const offPlayer = usePlayer.subscribe((state, before) => {
    if (state.nowPlaying?.videoId !== before.nowPlaying?.videoId || state.status !== before.status) sample();
  });
  // Switched off: clear the report on the server, as the phone does.
  const offShare = useShareListening.subscribe((state) => {
    if (!state.share) {
      stop();
      void put(null);
    }
  });

  return () => {
    offPlayer();
    offShare();
    stop();
  };
}
