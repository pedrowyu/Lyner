import { useEffect, useState } from 'react';
import { useNavigate } from 'react-router';
import { PageHeader } from '@/components/PageHeader';
import { agoText, getNotifications, markNotificationsRead, type NotificationsData } from '@/data/profile/social';
import { useProfile } from '@/data/profile/store';
import { ProfileHttpError } from '@/data/profile/types';
import { useT } from '@/i18n';
import { SocialAvatar, SocialSignInPrompt } from './socialShared';

/**
 * Follows, playlist follows and invitations, newest first. Opening it marks
 * them read, as on the phone. A Souls or collaborative-playlist invitation
 * opens its link (a lyner.pages.dev page); the rest open the actor's profile.
 */
export default function NotificationsPage() {
  const t = useT();
  const navigate = useNavigate();
  const account = useProfile((s) => s.account);
  const clearAccount = useProfile((s) => s.clearAccount);
  const session = account?.session ?? null;

  const [data, setData] = useState<NotificationsData | null>(null);
  const [loading, setLoading] = useState(true);
  const [problem, setProblem] = useState<string | null>(null);

  useEffect(() => {
    if (!session) return;
    let cancelled = false;
    void (async () => {
      try {
        const next = await getNotifications(session);
        if (cancelled) return;
        setData(next);
        // Opening the page marks everything read, as on the phone.
        await markNotificationsRead(session).catch(() => undefined);
      } catch (e) {
        if (cancelled) return;
        if (e instanceof ProfileHttpError && e.status === 401) {
          clearAccount();
        } else {
          setProblem(t.social.error);
        }
      } finally {
        if (!cancelled) setLoading(false);
      }
    })();
    return () => {
      cancelled = true;
    };
  }, [session, clearAccount, t.social.error]);

  function lineFor(kind: string, actorName: string, extra: { title?: string }): string | null {
    switch (kind) {
      case 'follow':
        return t.social.notifFollow(actorName);
      case 'playlist_follow':
        return t.social.notifPlaylistFollow(actorName, extra.title ?? '');
      case 'souls_invite':
        return t.social.notifSoulsInvite(actorName);
      case 'group_invite':
        return t.social.notifGroupInvite(actorName, extra.title ?? '');
      default:
        return null;
    }
  }

  return (
    <div className="mx-(--body-gutter) pb-24">
      <PageHeader title={t.social.notificationsTitle} />
      {!account ? (
        <SocialSignInPrompt />
      ) : (
        <div className="mx-auto mt-5 max-w-[640px]">
          {problem && <p className="mt-4 type-body text-red">{problem}</p>}
          {loading ? (
            <p className="mt-8 type-body text-secondary">{t.common.loading}</p>
          ) : (
            <>
              {data && data.unread_messages > 0 && (
                <button
                  className="flex w-full items-center gap-3 rounded-[10px] bg-quinary px-3 py-2.5 text-start hover:bg-quaternary"
                  onClick={() => navigate('/chat')}
                >
                  <span className="grid min-w-6 place-items-center rounded-full bg-key px-2 py-0.5 type-subhead-emphasized text-white">
                    {data.unread_messages}
                  </span>
                  <span className="type-body-emphasized">{t.social.unreadMessages(data.unread_messages)}</span>
                </button>
              )}
              {data && data.notifications.length === 0 && data.unread_messages === 0 ? (
                <p className="mt-8 type-body text-secondary">{t.social.notificationsEmpty}</p>
              ) : (
                <ul className="mt-4">
                  {data?.notifications.map((n) => {
                    const actor = n.actor;
                    if (!actor) return null;
                    const name = actor.name || `@${actor.handle}`;
                    const line = lineFor(n.kind, name, n.data);
                    if (!line) return null;
                    const link = typeof n.data.link === 'string' ? n.data.link : '';
                    return (
                      <li key={n.id}>
                        <div
                          className={`flex w-full items-center gap-3 rounded-[10px] px-1 py-2.5 ${n.read ? '' : 'bg-key/10'}`}
                        >
                          <button
                            className="flex min-w-0 flex-1 items-center gap-3 text-start"
                            onClick={() => navigate(`/profile/${actor.handle}`)}
                          >
                            <SocialAvatar src={actor.avatar} name={name} size={46} />
                            <span className="min-w-0 flex-1">
                              <span className="block type-body">{line}</span>
                              <span className="block type-callout text-secondary">{agoText(n.at, t)}</span>
                            </span>
                          </button>
                          {link && (
                            <a
                              className="flex-none rounded-pill bg-key px-4 py-1.5 type-body-emphasized text-white hover:brightness-[1.08]"
                              href={link}
                              target="_blank"
                              rel="noreferrer"
                            >
                              {t.social.notifJoin}
                            </a>
                          )}
                        </div>
                      </li>
                    );
                  })}
                </ul>
              )}
            </>
          )}
        </div>
      )}
    </div>
  );
}
