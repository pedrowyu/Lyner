import { afterEach, describe, expect, it, vi } from 'vitest';
import {
  followProfile,
  getPeople,
  getProfile,
  me,
  searchPeople,
  signIn,
  updateProfile,
} from './client';
import { ProfileHttpError } from './types';

const PROFILE = {
  id: '0123456789abcdef01234567',
  handle: 'pedro',
  name: 'Pedro',
  bio: 'ouvinte',
  avatar: 'https://lyner.pages.dev/api/profiles/img/0123456789abcdef01234567/avatar?v=1',
  banner: '',
  followers: 3,
  following: 2,
  playlists: [{ id: 'VL123', title: 'Favoritas', cover: '', count: 12 }],
};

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

describe('profile client', () => {
  it('signs in with the Google token and returns the session + profile', async () => {
    const fetchMock = mockFetch(200, { session: 'a'.repeat(64), profile: PROFILE });
    const result = await signIn('google-token');
    expect(result.session).toBe('a'.repeat(64));
    expect(result.profile.handle).toBe('pedro');
    const [url, init] = lastCall(fetchMock);
    expect(url).toContain('/api/profiles/session');
    expect(init.method).toBe('POST');
    expect(JSON.parse(init.body as string)).toEqual({ google: 'google-token' });
  });

  it('sends the session as a Bearer token', async () => {
    const fetchMock = mockFetch(200, PROFILE);
    await me('b'.repeat(64));
    const [, init] = lastCall(fetchMock);
    expect((init.headers as Record<string, string>).Authorization).toBe(`Bearer ${'b'.repeat(64)}`);
  });

  it('updates the handle, name and bio', async () => {
    const fetchMock = mockFetch(200, { ...PROFILE, handle: 'pedro2' });
    const view = await updateProfile('c'.repeat(64), { handle: 'pedro2', name: 'Pedro', bio: '' });
    expect(view.handle).toBe('pedro2');
    const [, init] = lastCall(fetchMock);
    expect(init.method).toBe('PUT');
    expect(JSON.parse(init.body as string)).toEqual({ handle: 'pedro2', name: 'Pedro', bio: '' });
  });

  it('reads a public profile without a session', async () => {
    const fetchMock = mockFetch(200, PROFILE);
    const view = await getProfile('pedro');
    expect(view.name).toBe('Pedro');
    const [url, init] = lastCall(fetchMock);
    expect(url).toContain('/api/profiles/@pedro');
    expect((init.headers as Record<string, string>).Authorization).toBeUndefined();
  });

  it('follows and unfollows with the right method', async () => {
    const fetchMock = mockFetch(200, { ...PROFILE, following_them: true });
    await followProfile('pedro', true, 'd'.repeat(64));
    expect(lastCall(fetchMock)[1].method).toBe('POST');
    await followProfile('pedro', false, 'd'.repeat(64));
    expect(lastCall(fetchMock)[1].method).toBe('DELETE');
  });

  it('searches people and reads followers', async () => {
    mockFetch(200, { people: [{ handle: 'pedro', name: 'Pedro', avatar: '' }] });
    const found = await searchPeople('ped');
    expect(found).toHaveLength(1);
    expect(found[0]?.handle).toBe('pedro');
    const people = await getPeople('pedro', 'followers');
    expect(people).toHaveLength(1);
  });

  it('throws the HTTP status on failure', async () => {
    mockFetch(409, { error: 'Handle taken' });
    await expect(updateProfile('e'.repeat(64), { handle: 'pedro', name: 'Pedro', bio: '' })).rejects.toMatchObject({
      status: 409,
    });
    await expect(updateProfile('e'.repeat(64), { handle: 'pedro', name: 'Pedro', bio: '' })).rejects.toBeInstanceOf(
      ProfileHttpError,
    );
  });

  it('throws status 0 when the network fails', async () => {
    vi.stubGlobal('fetch', vi.fn(async () => {
      throw new Error('down');
    }) as unknown as typeof fetch);
    await expect(me('f'.repeat(64))).rejects.toMatchObject({ status: 0 });
  });
});
