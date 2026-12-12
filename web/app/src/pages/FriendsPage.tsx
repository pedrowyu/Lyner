import { useCallback, useEffect, useState } from 'react';
import { useNavigate } from 'react-router';
import { PageHeader } from '@/components/PageHeader';
import { playTrack } from '@/components/music/play';
import type { MusicItem } from '@/data/music/types';
import { useShareListening } from '@/data/profile/nowPlaying';
import {
  agoText,
  getFollowedPlaylists,
  getFriends,
  type FollowedPlaylist,
  type Friend,
  type NowPlayingTrack,
} from '@/data/profile/social';
import { useProfile } from '@/data/profile/store';
import { ProfileHttpError } from '@/data/profile/types';
import { useT } from '@/i18n';
import { settingsUi } from './settingsStyles';
import { SocialAvatar, SocialSignInPrompt } from './socialShared';

/** A friend's track as a playable item. */
function trackToItem(track: NowPlayingTrack): MusicItem {
  return {
    kind: 'song',
    id: track.id,
    title: track.title,
    subtitle: track.artist,
    artists: track.artist ? [{ name: track.artist, id: null }] : [],
    album: null,
    durationSec: null,
    explicit: false,
    thumbnail: track.artwork || null,
    wide: false,
  };
}

/**
 * Who you follow, each with what they are listening to now (or last
 * listened to): tap the song to play it, the person to open their profile.
 * Mirrors the Android app's FriendsPage, including the 30-second refresh
 * and the share-listening switch.
 */
export default function FriendsPage() {
  const t = useT();
  const navigate = useNavigate();
  const account = useProfile((s) => s.account);
  const clearAccount = useProfile((s) => s.clearAccount);
  const share = useShareListening((s) => s.share);
  const setShare = useShareListening((s) => s.setShare);
  const session = account?.session ?? null;

  const [friends, setFriends] = useState<Friend[] | null>(null);
  const [lists, setLists] = useState<FollowedPlaylist[]>([]);
  const [loading, setLoading] = useState(true);
  const [problem, setProblem] = useState<string | null>(null);

  const load = useCallback(
    async (quiet: boolean) => {
      if (!session) return;
      if (!quiet) setLoading(true);
      try {
        setFriends(await getFriends(session));
        setProblem(null);
      } catch (e) {
        if (e instanceof ProfileHttpError && e.status === 401) {
          clearAccount();
        } else if (!quiet) {
          setProblem(t.social.error);
        }
      } finally {
        if (!quiet) setLoading(false);
      }
    },
    [session, clearAccount, t.social.error],
  );

  useEffect(() => {
    void load(false);
  }, [load]);

  // Asked again every 30 seconds, as on the phone.
  useEffect(() => {
    if (!session) return;
    const timer = window.setInterval(() => void load(true), 30_000);
    return () => window.clearInterval(timer);
  }, [session, load]);

  // Playlists from other profiles that you follow.
  useEffect(() => {
    if (!session) return;
    let cancelled = false;
    void getFollowedPlaylists(session)
      .then((rows) => {
        if (!cancelled) setLists(rows);
      })
      .catch(() => {
        // Best effort: the friends list is the page; this section just stays empty.
      });
    return () => {
      cancelled = true;
    };
  }, [session]);

  return (
    <div className="mx-(--body-gutter) pb-24">
      <PageHeader title={t.social.title} />
      {!account ? (
        <SocialSignInPrompt />
      ) : (
        <>
          <div className="mx-auto mt-5 max-w-[640px]">
            <div className={settingsUi.group}>
              <label className={settingsUi.controlRow}>
                <span>{t.social.shareListening}</span>
                <input
                  type="checkbox"
                  className={settingsUi.switch}
                  checked={share}
                  onChange={(e) => setShare(e.currentTarget.checked)}
                />
              </label>
            </div>
            <div className="mt-2 flex justify-end">
              <button
                className="type-body text-key hover:underline"
                onClick={() => navigate('/chat')}
              >
                {t.social.messagesTitle} →
              </button>
            </div>
          </div>
          {problem && <p className="mt-4 type-body text-red">{problem}</p>}
          {loading ? (
            <p className="mt-8 type-body text-secondary">{t.common.loading}</p>
          ) : friends?.length === 0 ? (
            <p className="mt-8 type-body text-secondary">{t.social.empty}</p>
          ) : (
            <ul className="mx-auto mt-4 max-w-[640px]">
              {friends?.map((f) => (
                <li key={f.handle}>
                  <div className="flex w-full items-center gap-3 rounded-[10px] px-1 py-2">
                    <button
                      className="relative flex-none"
                      onClick={() => navigate(`/profile/${f.handle}`)}
                      aria-label={f.name || `@${f.handle}`}
                    >
                      <SocialAvatar src={f.avatar} name={f.name || f.handle} size={52} />
                      {f.live && (
                        <span
                          className="absolute right-0 bottom-0 size-4 rounded-full border-2 border-white"
                          style={{ backgroundColor: '#34d399' }}
                          aria-hidden="true"
                        />
                      )}
                    </button>
                    <div className="min-w-0 flex-1">
                      <button
                        className="block max-w-full truncate text-start type-title-3-emphasized hover:underline"
                        onClick={() => navigate(`/profile/${f.handle}`)}
                      >
                        {f.name || `@${f.handle}`}
                      </button>
                      {f.track ? (
                        <>
                          <button
                            className="block max-w-full truncate text-start type-body text-key hover:underline"
                            onClick={() => playTrack(trackToItem(f.track!))}
                          >
                            {f.live ? '♪ ' : '♫ '}
                            {f.track.title}
                            {f.track.artist ? ` • ${f.track.artist}` : ''}
                          </button>
                          <p className="type-callout text-secondary">
                            {f.live ? t.social.listeningNow : agoText(f.at, t)}
                          </p>
                        </>
                      ) : (
                        <p className="type-body text-secondary">@{f.handle}</p>
                      )}
                    </div>
                    {f.track?.artwork ? (
                      <button
                        className="flex-none"
                        onClick={() => playTrack(trackToItem(f.track!))}
                        aria-label={f.track.title}
                      >
                        <img
                          src={f.track.artwork}
                          alt=""
                          width={48}
                          height={48}
                          className="rounded-[6px] object-cover"
                          referrerPolicy="no-referrer"
                        />
                      </button>
                    ) : null}
                  </div>
                </li>
              ))}
            </ul>
          )}
          {lists.length > 0 && (
            <>
              <h2 className="mx-auto mt-8 max-w-[640px] type-title-2-emphasized">{t.social.followedPlaylists}</h2>
              <ul className="mx-auto mt-2 max-w-[640px]">
                {lists.map((p) => (
                  <li key={`${p.owner.handle}/${p.id}`}>
                    <button
                      className="flex w-full items-center gap-3 rounded-[10px] px-1 py-2 text-start hover:bg-quinary"
                      onClick={() => navigate(`/playlist/${encodeURIComponent(p.id)}`)}
                    >
                      {p.cover ? (
                        <img
                          src={p.cover}
                          alt=""
                          width={56}
                          height={56}
                          className="flex-none rounded-[8px] object-cover"
                          referrerPolicy="no-referrer"
                        />
                      ) : (
                        <span
                          className="grid size-14 flex-none place-items-center rounded-[8px] bg-key text-white type-title-2-emphasized"
                          aria-hidden="true"
                        >
                          {p.title.slice(0, 1).toUpperCase()}
                        </span>
                      )}
                      <span className="min-w-0 flex-1">
                        <span className="block truncate type-title-3-emphasized">{p.title}</span>
                        <span className="block truncate type-callout text-secondary">@{p.owner.handle}</span>
                      </span>
                    </button>
                  </li>
                ))}
              </ul>
            </>
          )}
        </>
      )}
    </div>
  );
}
