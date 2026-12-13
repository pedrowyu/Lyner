import { config } from '@/config';
import {
  ProfileHttpError,
  type PersonSummary,
  type ProfileView,
} from './types';

/** The profile server origin (the Lyner site). Overridable for local testing. */
export const PROFILE_SERVER = config.profileServerUrl;

interface RequestOptions {
  method?: string;
  body?: unknown;
  /** The Lyner session token (Bearer), when the viewer is signed in. */
  token?: string | null;
}

/**
 * One call to the profile API, mirroring SoulsClient.request: JSON in and
 * out, the session as a Bearer token, and the HTTP status on failure.
 * A 4xx/5xx with a JSON `{error}` body keeps the server's message.
 */
export async function profileRequest<T>(path: string, options: RequestOptions = {}): Promise<T> {
  const { method = 'GET', body, token } = options;
  let response: Response;
  try {
    response = await fetch(`${PROFILE_SERVER}${path}`, {
      method,
      headers: {
        Accept: 'application/json',
        ...(token ? { Authorization: `Bearer ${token}` } : {}),
        ...(body !== undefined ? { 'Content-Type': 'application/json' } : {}),
      },
      ...(body !== undefined ? { body: JSON.stringify(body) } : {}),
    });
  } catch {
    throw new ProfileHttpError(0, 'Network error');
  }
  let data: unknown = null;
  try {
    data = await response.json();
  } catch {
    data = null;
  }
  if (!response.ok) {
    const message =
      data && typeof data === 'object' && 'error' in data && typeof data.error === 'string'
        ? data.error
        : undefined;
    throw new ProfileHttpError(response.status, message);
  }
  return data as T;
}

/** Signs in with a Google access token and returns the session + profile. */
export async function signIn(googleToken: string): Promise<{ session: string; profile: ProfileView }> {
  return profileRequest<{ session: string; profile: ProfileView }>('/api/profiles/session', {
    method: 'POST',
    body: { google: googleToken },
  });
}

/** Signs out: the server forgets the session token. */
export async function signOut(session: string): Promise<void> {
  await profileRequest('/api/profiles/session', { method: 'DELETE', token: session });
}

/** The signed-in profile, with its public playlists and counts. */
export async function me(session: string): Promise<ProfileView> {
  return profileRequest<ProfileView>('/api/profiles/me', { token: session });
}

/** Changes the @handle, name and bio. The server answers with the new view. */
export async function updateProfile(
  session: string,
  patch: { handle: string; name: string; bio: string },
): Promise<ProfileView> {
  return profileRequest<ProfileView>('/api/profiles/me', {
    method: 'PUT',
    body: { handle: patch.handle.trim(), name: patch.name.trim(), bio: patch.bio.trim() },
    token: session,
  });
}

/**
 * Sets the photo or the banner from a JPEG data URL (see image.ts), or
 * removes it with an empty string — the server answers with the new view.
 */
export async function setProfileImage(
  session: string,
  kind: 'avatar' | 'banner',
  image: string,
): Promise<ProfileView> {
  return profileRequest<ProfileView>(`/api/profiles/me/${kind}`, {
    method: 'PUT',
    body: { image },
    token: session,
  });
}

/** Someone's public profile by @handle (signed-out viewers see it too). */
export async function getProfile(handle: string, token?: string | null): Promise<ProfileView> {
  return profileRequest<ProfileView>(`/api/profiles/@${encodeURIComponent(handle)}`, { token });
}

/** Follows or unfollows someone; the server answers with the new view. */
export async function followProfile(
  handle: string,
  on: boolean,
  token: string,
): Promise<ProfileView> {
  return profileRequest<ProfileView>(`/api/profiles/@${encodeURIComponent(handle)}/follow`, {
    method: on ? 'POST' : 'DELETE',
    token,
  });
}

/** Someone's followers or following, newest first. */
export async function getPeople(
  handle: string,
  which: 'followers' | 'following',
  token?: string | null,
): Promise<PersonSummary[]> {
  const data = await profileRequest<{ people: PersonSummary[] }>(
    `/api/profiles/@${encodeURIComponent(handle)}/${which}`,
    { token },
  );
  return data.people ?? [];
}

/** People whose @handle or name matches the query (needs 2+ characters). */
export async function searchPeople(query: string, token?: string | null): Promise<PersonSummary[]> {
  const data = await profileRequest<{ people: PersonSummary[] }>(
    `/api/profiles/search?q=${encodeURIComponent(query.trim())}`,
    { token },
  );
  return data.people ?? [];
}
