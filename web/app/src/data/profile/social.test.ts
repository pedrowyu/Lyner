import { afterEach, describe, expect, it, vi } from 'vitest';
import {
  deleteMessage,
  getChats,
  getFollowedPlaylists,
  getFriends,
  getNotifications,
  getThread,
  markNotificationsRead,
  reportNowPlaying,
  sendMessage,
} from './social';
import { ProfileHttpError } from './types';

const SONG = { id: 'dQw4w9WgXcQ', title: 'Never Gonna Give You Up', artist: 'Rick Astley', artwork: '' };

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

describe('social client', () => {
  it('lists friends with their listening-now track', async () => {
    const fetchMock = mockFetch(200, {
      friends: [{ handle: 'ana', name: 'Ana', avatar: '', track: SONG, at: 1700000000, live: true }],
    });
    const friends = await getFriends('a'.repeat(64));
    expect(friends).toHaveLength(1);
    expect(friends[0]?.live).toBe(true);
    const [url, init] = lastCall(fetchMock);
    expect(url).toContain('/api/profiles/me/friends');
    expect((init.headers as Record<string, string>).Authorization).toBe(`Bearer ${'a'.repeat(64)}`);
  });

  it('lists chats and reads a thread', async () => {
    const fetchMock = mockFetch(200, {
      chats: [{ with: { handle: 'ana', name: 'Ana', avatar: '' }, last: { id: 1, mine: false, text: 'oi', song: null, playlist: null, at: 1 }, unread: 2 }],
    });
    const chats = await getChats('b'.repeat(64));
    expect(chats[0]?.unread).toBe(2);
    expect(lastCall(fetchMock)[0]).toContain('/api/profiles/me/chats');

    const threadMock = mockFetch(200, { with: { handle: 'ana', name: 'Ana', avatar: '' }, can_send: true, messages: [] });
    const thread = await getThread('b'.repeat(64), 'ana');
    expect(thread.can_send).toBe(true);
    expect(lastCall(threadMock)[0]).toContain('/api/profiles/me/chats/@ana?after=0');
  });

  it('sends text, a song and a playlist with only the allowed keys', async () => {
    const fetchMock = mockFetch(200, { id: 7, mine: true, text: 'olha essa', song: SONG, playlist: null, at: 2 });
    const sent = await sendMessage('c'.repeat(64), 'ana', {
      text: 'olha essa',
      song: SONG,
      playlist: { owner: 'pedro', id: 'PL123', title: 'Favoritas', cover: '' },
    });
    expect(sent.id).toBe(7);
    const [, init] = lastCall(fetchMock);
    expect(init.method).toBe('POST');
    expect(JSON.parse(init.body as string)).toEqual({
      text: 'olha essa',
      song: SONG,
      playlist: { owner: 'pedro', id: 'PL123', title: 'Favoritas', cover: '' },
    });
  });

  it('deletes a message and reports now-playing (and clears it)', async () => {
    const fetchMock = mockFetch(200, { ok: true });
    await deleteMessage('d'.repeat(64), 'ana', 7);
    let [, init] = lastCall(fetchMock);
    expect(init.method).toBe('DELETE');
    expect(lastCall(fetchMock)[0]).toContain('/api/profiles/me/chats/@ana/7');

    await reportNowPlaying('d'.repeat(64), SONG);
    [, init] = lastCall(fetchMock);
    expect(init.method).toBe('PUT');
    expect(JSON.parse(init.body as string)).toEqual(SONG);

    await reportNowPlaying('d'.repeat(64), null);
    expect(JSON.parse(lastCall(fetchMock)[1].body as string)).toEqual({});
  });

  it('reads and marks notifications, and lists followed playlists', async () => {
    const fetchMock = mockFetch(200, { unread: 1, unread_messages: 2, notifications: [] });
    const data = await getNotifications('e'.repeat(64));
    expect(data.unread_messages).toBe(2);
    await markNotificationsRead('e'.repeat(64));
    expect(lastCall(fetchMock)[1].method).toBe('POST');

    const listsMock = mockFetch(200, {
      playlists: [{ id: 'PL123', title: 'Favoritas', cover: '', count: 12, owner: { handle: 'ana', name: 'Ana', avatar: '' } }],
    });
    const lists = await getFollowedPlaylists('e'.repeat(64));
    expect(lists).toHaveLength(1);
    expect(lastCall(listsMock)[0]).toContain('/api/profiles/me/followed-playlists');
  });

  it('throws the HTTP status on failure', async () => {
    mockFetch(403, { error: 'Follow them first' });
    await expect(sendMessage('f'.repeat(64), 'ana', { text: 'oi' })).rejects.toMatchObject({ status: 403 });
    await expect(sendMessage('f'.repeat(64), 'ana', { text: 'oi' })).rejects.toBeInstanceOf(ProfileHttpError);
  });
});
