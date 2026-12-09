import { afterEach, describe, expect, it, vi } from 'vitest';
import type { Track } from '@/data/music/types';
import {
  fetchCoverAsDataUrl,
  getPublicPlaylist,
  loadYouTubePlaylist,
  publicId,
  publishPlaylist,
  toPublicTracks,
  unpublishPlaylist,
} from './playlists';
import { ProfileHttpError } from './types';

vi.mock('@/data/music/api', () => ({
  fetchPlaylist: vi.fn(),
}));

import { fetchPlaylist } from '@/data/music/api';

const mockedFetchPlaylist = vi.mocked(fetchPlaylist);

function track(over: Partial<Track> & { videoId: string }): Track {
  return {
    title: 'Song',
    artists: [{ name: 'Artist', id: null }],
    album: null,
    durationSec: 200,
    explicit: false,
    thumbnail: 'https://i.ytimg.com/vi/AAAAAAAAAAA/hqdefault.jpg',
    index: null,
    plays: null,
    ...over,
  };
}

function mockFetch(status: number, body: unknown) {
  const fetchMock = vi.fn(async () => ({
    ok: status >= 200 && status < 300,
    status,
    json: async () => body,
  }));
  vi.stubGlobal('fetch', fetchMock as unknown as typeof fetch);
  return fetchMock;
}

/** The most recent fetch call as [url, init]. */
function lastCall(fetchMock: ReturnType<typeof mockFetch>): [string, RequestInit] {
  const call = fetchMock.mock.calls.at(-1);
  if (!call) throw new Error('fetch was not called');
  return call as unknown as [string, RequestInit];
}

afterEach(() => {
  vi.unstubAllGlobals();
  vi.restoreAllMocks();
});

describe('publicId', () => {
  it('strips the VL prefix from a YouTube browse id', () => {
    expect(publicId('VLPLd4XnN6f35AQ')).toBe('PLd4XnN6f35AQ');
    expect(publicId('PLd4XnN6f35AQ')).toBe('PLd4XnN6f35AQ');
  });

  it('keeps Souls/group server ids', () => {
    expect(publicId('souls:abc|some-id-123')).toBe('souls-some-id-123');
    expect(publicId('group:abc|other-id')).toBe('group-other-id');
  });
});

describe('toPublicTracks', () => {
  it('keeps valid tracks, joins artists, drops bad ids and duplicates, caps at 200', () => {
    const tracks = [
      track({ videoId: 'AAAAAAAAAAA', title: '  First  ', artists: [{ name: 'A', id: null }, { name: 'B', id: null }] }),
      track({ videoId: 'AAAAAAAAAAA', title: 'Dupe' }),
      track({ videoId: 'short', title: 'Bad id' }),
      track({ videoId: 'BBBBBBBBBBB', title: '', thumbnail: null }),
      ...Array.from({ length: 250 }, (_, i) => track({ videoId: `C${String(i).padStart(10, '0')}` })),
    ];
    const out = toPublicTracks(tracks);
    expect(out).toHaveLength(200);
    expect(out[0]).toEqual({
      id: 'AAAAAAAAAAA',
      title: 'First',
      artist: 'A, B',
      artwork: 'https://i.ytimg.com/vi/AAAAAAAAAAA/hqdefault.jpg',
    });
    expect(out[1]).toEqual({ id: 'BBBBBBBBBBB', title: '?', artist: 'Artist', artwork: '' });
  });
});

describe('publish/unpublish', () => {
  const session = 'a'.repeat(64);
  const body = {
    id: 'PLd4XnN6f35AQ',
    title: 'ex.k',
    cover: 'https://i.ytimg.com/vi/AAAAAAAAAAA/hqdefault.jpg',
    tracks: [{ id: 'AAAAAAAAAAA', title: 'Song', artist: 'Artist', artwork: '' }],
  };

  it('publishes with a PUT and the public tracks', async () => {
    const fetchMock = mockFetch(200, { ok: true });
    await publishPlaylist(session, body);
    const [url, init] = lastCall(fetchMock);
    expect(url).toContain('/api/profiles/me/playlists/PLd4XnN6f35AQ');
    expect(init.method).toBe('PUT');
    expect((init.headers as Record<string, string>).Authorization).toBe(`Bearer ${session}`);
    const sent = JSON.parse(init.body as string);
    expect(sent.title).toBe('ex.k');
    expect(sent.tracks).toHaveLength(1);
    expect('image' in sent).toBe(false);
  });

  it('sends a picked cover as image and an empty cover for the server to fill in', async () => {
    const fetchMock = mockFetch(200, { ok: true });
    await publishPlaylist(session, { ...body, cover: '', image: 'data:image/jpeg;base64,abc' });
    const [, init] = lastCall(fetchMock);
    const sent = JSON.parse(init.body as string);
    expect(sent.image).toBe('data:image/jpeg;base64,abc');
    expect(sent.cover).toBe('');
  });

  it('unpublishes with a DELETE', async () => {
    const fetchMock = mockFetch(200, { ok: true });
    await unpublishPlaylist(session, 'PLd4XnN6f35AQ');
    const [url, init] = lastCall(fetchMock);
    expect(url).toContain('/api/profiles/me/playlists/PLd4XnN6f35AQ');
    expect(init.method).toBe('DELETE');
  });

  it('surfaces a 409 as a ProfileHttpError', async () => {
    mockFetch(409, { message: 'Too many public playlists' });
    await expect(publishPlaylist(session, body)).rejects.toBeInstanceOf(ProfileHttpError);
  });
});

describe('getPublicPlaylist', () => {
  it('loads the published copy with its tracks', async () => {
    const detail = {
      id: 'PLd4XnN6f35AQ',
      title: 'ex.k',
      cover: '',
      tracks: [{ id: 'AAAAAAAAAAA', title: 'Song', artist: 'Artist', artwork: '' }],
      owner: { handle: 'pedro', name: 'Pedro', avatar: '' },
    };
    mockFetch(200, detail);
    const result = await getPublicPlaylist('pedro', 'PLd4XnN6f35AQ', 'a'.repeat(64));
    expect(result.tracks).toHaveLength(1);
    expect(result.title).toBe('ex.k');
  });
});

describe('loadYouTubePlaylist', () => {
  it('pages through continuations and caps at 200 tracks', async () => {
    const chunk = (n: number, more: boolean) => ({
      data: Array.from({ length: n }, (_, i) => track({ videoId: `D${String(i).padStart(10, '0')}` })),
      next: more ? async () => chunk(150, false) : null,
    });
    mockedFetchPlaylist.mockResolvedValueOnce({
      page: {
        id: 'PL1',
        title: 'Big',
        subtitle: '',
        meta: '',
        description: null,
        thumbnail: 'https://example.com/t.jpg',
        artists: [],
        explicit: false,
        library: null,
        tracks: [track({ videoId: 'AAAAAAAAAAA' })],
      } as never,
      more: async () => chunk(150, true),
    });
    const result = await loadYouTubePlaylist('PL1');
    expect(result.title).toBe('Big');
    expect(result.tracks).toHaveLength(200);
  });
});

describe('fetchCoverAsDataUrl', () => {
  it('re-encodes the stored bytes as a data URL', async () => {
    const bytes = new Uint8Array([0xff, 0xd8, 0xff]);
    vi.stubGlobal(
      'fetch',
      vi.fn(async () => ({
        ok: true,
        blob: async () => new Blob([bytes], { type: 'image/jpeg' }),
      })) as unknown as typeof fetch,
    );
    const url = await fetchCoverAsDataUrl('https://lyner.pages.dev/api/profiles/img/x/pl/y?v=1');
    expect(url).toBe('data:image/jpeg;base64,/9j/');
  });
});
