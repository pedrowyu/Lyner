// @vitest-environment happy-dom
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { create } from 'zustand';

interface MockNowPlaying {
  videoId: string;
  title: string;
  artist: string;
  artworkUrl: string | null;
  durationSec: number;
  streamInfo: string | null;
  stream: null;
}

interface MockPlayerState {
  nowPlaying: MockNowPlaying | null;
  status: 'idle' | 'playing' | 'paused';
  queue: { track: { videoId: string; title: string; artists: { name: string; id: string | null }[]; album: { name: string; id: string | null } | null; durationSec: number | null; thumbnail: string | null } }[];
  index: number;
}

const player = create<MockPlayerState>()(() => ({
  nowPlaying: null,
  status: 'idle',
  queue: [],
  index: -1,
}));

vi.mock('@/state/player', () => ({ usePlayer: player }));
vi.mock('./sync', () => ({ onPlayCounted: vi.fn() }));

// Dynamic import: the player mock above is hoisted, so the recorder must
// be loaded after the mock store exists (as in historyReporting.test.ts).
const { playThresholdMs, startListeningRecorder } = await import('./recorder');
import { readOwnBucket } from './store';

const TRACK = {
  videoId: 'dQw4w9WgXcQ',
  title: 'Never Gonna Give You Up',
  artist: 'Rick Astley',
  artworkUrl: null,
  durationSec: 213,
  streamInfo: null,
  stream: null,
};

function play(): void {
  player.setState({
    nowPlaying: TRACK,
    status: 'playing',
    queue: [
      {
        track: {
          videoId: 'dQw4w9WgXcQ',
          title: 'Never Gonna Give You Up',
          artists: [{ name: 'Rick Astley', id: 'UC123' }],
          album: { name: 'Whenever You Need Somebody', id: 'MPREb_abc' },
          durationSec: 213,
          thumbnail: null,
        },
      },
    ],
    index: 0,
  });
}

beforeEach(() => {
  vi.useFakeTimers();
  localStorage.clear();
  player.setState({ nowPlaying: null, status: 'idle', queue: [], index: -1 });
});

afterEach(() => {
  vi.useRealTimers();
  vi.restoreAllMocks();
  localStorage.clear();
});

describe('listening recorder', () => {
  it('counts a play at half the track, never before thirty seconds', () => {
    expect(playThresholdMs(213_000)).toBe(106_500);
    expect(playThresholdMs(600_000)).toBe(240_000);
    expect(playThresholdMs(40_000)).toBe(30_000);
    expect(playThresholdMs(0)).toBe(30_000);
  });

  it('records minutes while playing and counts one play', () => {
    const stop = startListeningRecorder();
    play();
    // First tick anchors the clock; the next ones contribute.
    vi.advanceTimersByTime(5_000);
    vi.advanceTimersByTime(5_000);
    vi.advanceTimersByTime(5_000);
    const month = `${new Date().getFullYear()}-${String(new Date().getMonth() + 1).padStart(2, '0')}`;
    const bucket = readOwnBucket(month);
    expect(bucket).not.toBeNull();
    expect(bucket?.tracks[0]?.ms).toBeGreaterThanOrEqual(10_000);
    expect(bucket?.tracks[0]?.plays).toBe(0);
    expect(bucket?.artists[0]?.name).toBe('Rick Astley');
    expect(bucket?.albums[0]?.name).toBe('Whenever You Need Somebody');

    // Past the 106.5s threshold: exactly one play, however long it runs.
    vi.advanceTimersByTime(110_000);
    const counted = readOwnBucket(month);
    expect(counted?.tracks[0]?.plays).toBe(1);
    vi.advanceTimersByTime(60_000);
    expect(readOwnBucket(month)?.tracks[0]?.plays).toBe(1);
    stop();
  });

  it('records nothing while paused', () => {
    const stop = startListeningRecorder();
    play();
    vi.advanceTimersByTime(10_000);
    player.setState({ status: 'paused' });
    vi.advanceTimersByTime(60_000);
    const month = `${new Date().getFullYear()}-${String(new Date().getMonth() + 1).padStart(2, '0')}`;
    const ms = readOwnBucket(month)?.tracks[0]?.ms ?? 0;
    expect(ms).toBeLessThan(20_000);
    stop();
  });
});
