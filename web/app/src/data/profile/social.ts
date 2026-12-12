import { useEffect, useState } from 'react';
import type { LocaleDict } from '@/i18n';
import { profileRequest } from './client';
import { useProfile } from './store';
import type { NowPlayingTrack, PersonSummary } from './types';

export type { NowPlayingTrack } from './types';

/**
 * Friends and chat (site/lib/social.js), mirroring the Android app's
 * SocialScreens.kt + ProfileClient social methods: who you follow and what
 * they are listening to now, one-to-one messages, notifications, and the
 * playlists you follow. Everything rides on the profile session from
 * ./client, and the CORS setup from PR #33 covers these endpoints too —
 * they all go through handleProfiles.
 */

/** A friend: someone you follow, with what they are listening to now. */
export interface Friend extends PersonSummary {
  track: NowPlayingTrack | null;
  /** Unix seconds of the last listening report. */
  at: number;
  /** True while the report is fresh (server: 15 minutes). */
  live: boolean;
}

/** One message in a thread. */
export interface ChatMessage {
  id: number;
  mine: boolean;
  text: string;
  song: NowPlayingTrack | null;
  playlist: SharedPlaylist | null;
  /** Unix seconds. */
  at: number;
}

/** A song or playlist shared in a message, as the server keeps it. */
export interface SharedPlaylist {
  owner: string;
  id: string;
  title: string;
  cover: string;
}

export interface ChatPreview {
  with: PersonSummary;
  last: ChatMessage | null;
  unread: number;
}

export interface Thread {
  with: PersonSummary;
  can_send: boolean;
  messages: ChatMessage[];
}

export interface SocialNotification {
  id: number;
  kind: string;
  read: boolean;
  /** Unix seconds. */
  at: number;
  data: { link?: string; title?: string; playlist?: string };
  actor: PersonSummary | null;
}

export interface NotificationsData {
  unread: number;
  unread_messages: number;
  notifications: SocialNotification[];
}

export interface FollowedPlaylist {
  id: string;
  title: string;
  cover: string;
  count: number;
  owner: PersonSummary;
}

const VIDEO_ID = /^[A-Za-z0-9_-]{11}$/;

/** "3 min", "2 h", "5 d" since [at] (unix seconds), like the Android app. */
export function agoText(at: number, t: LocaleDict): string {
  const s = Math.max(0, Math.floor(Date.now() / 1000) - at);
  if (s < 3600) return t.social.agoMinutes(Math.max(1, Math.floor(s / 60)));
  if (s < 86_400) return t.social.agoHours(Math.floor(s / 3600));
  return t.social.agoDays(Math.floor(s / 86_400));
}

/** Who you follow, each with what they are listening to now. */
export async function getFriends(session: string): Promise<Friend[]> {
  const data = await profileRequest<{ friends: Friend[] }>('/api/profiles/me/friends', { token: session });
  return data.friends ?? [];
}

/** Conversations, newest first. */
export async function getChats(session: string): Promise<ChatPreview[]> {
  const data = await profileRequest<{ chats: ChatPreview[] }>('/api/profiles/me/chats', { token: session });
  return data.chats ?? [];
}

/** One conversation: the whole recent thread (after=0), so a message deleted on either side goes from both. */
export async function getThread(session: string, handle: string, after = 0): Promise<Thread> {
  return profileRequest<Thread>(`/api/profiles/me/chats/@${encodeURIComponent(handle)}?after=${after}`, {
    token: session,
  });
}

export interface SendMessageBody {
  text: string;
  song?: NowPlayingTrack;
  playlist?: SharedPlaylist;
}

/** Sends a message: text (≤1000 chars), a song, a playlist, or a mix of them. */
export async function sendMessage(
  session: string,
  handle: string,
  body: SendMessageBody,
): Promise<ChatMessage> {
  // The server only allows exactly these keys.
  return profileRequest<ChatMessage>(`/api/profiles/me/chats/@${encodeURIComponent(handle)}`, {
    method: 'POST',
    token: session,
    body: {
      text: body.text.slice(0, 1000),
      ...(body.song ? { song: body.song } : {}),
      ...(body.playlist ? { playlist: body.playlist } : {}),
    },
  });
}

/** Deletes one of your own messages, for both people in the conversation. */
export async function deleteMessage(session: string, handle: string, id: number): Promise<void> {
  await profileRequest(`/api/profiles/me/chats/@${encodeURIComponent(handle)}/${id}`, {
    method: 'DELETE',
    token: session,
  });
}

/** Unread notifications and unread messages, for the bell and the chat badge. */
export async function getNotifications(session: string): Promise<NotificationsData> {
  return profileRequest<NotificationsData>('/api/profiles/me/notifications', { token: session });
}

/** Marks all notifications read. */
export async function markNotificationsRead(session: string): Promise<void> {
  await profileRequest('/api/profiles/me/notifications', { method: 'POST', token: session, body: {} });
}

/** Playlists from other profiles that you follow. */
export async function getFollowedPlaylists(session: string): Promise<FollowedPlaylist[]> {
  const data = await profileRequest<{ playlists: FollowedPlaylist[] }>('/api/profiles/me/followed-playlists', {
    token: session,
  });
  return data.playlists ?? [];
}

/** Tells friends what is playing; null clears it. */
export async function reportNowPlaying(session: string, song: NowPlayingTrack | null): Promise<void> {
  await profileRequest('/api/profiles/me/now-playing', {
    method: 'PUT',
    token: session,
    body: song ?? {},
  });
}

/** Unread message count for the sidebar badge, refreshed every minute while signed in. */
export function useUnreadMessages(): number {
  const account = useProfile((s) => s.account);
  const session = account?.session ?? null;
  const [unread, setUnread] = useState(0);

  useEffect(() => {
    if (!session) {
      setUnread(0);
      return;
    }
    let cancelled = false;
    const load = () => {
      void getNotifications(session)
        .then((d) => {
          if (!cancelled) setUnread(d.unread_messages);
        })
        .catch(() => undefined);
    };
    load();
    const timer = window.setInterval(load, 60_000);
    return () => {
      cancelled = true;
      window.clearInterval(timer);
    };
  }, [session]);

  return unread;
}
