import { useCallback, useEffect, useState } from 'react';
import { useNavigate } from 'react-router';
import { PageHeader } from '@/components/PageHeader';
import {
  getChats,
  getFriends,
  type ChatPreview,
  type Friend,
} from '@/data/profile/social';
import { useProfile } from '@/data/profile/store';
import { ProfileHttpError } from '@/data/profile/types';
import { useT } from '@/i18n';
import { SocialAvatar, SocialSignInPrompt } from './socialShared';

/** The last message, as one line: "You: …" when it is yours. */
function previewText(chat: ChatPreview, t: ReturnType<typeof useT>): string {
  const last = chat.last;
  if (!last) return '';
  let text = '';
  if (last.text) text = last.text;
  else if (last.song) text = `♪ ${last.song.title}`;
  else if (last.playlist) text = `≡ ${last.playlist.title}`;
  return last.mine ? t.social.you(text) : text;
}

/**
 * Conversations, newest first, and a way to start one with a friend.
 * Mirrors the Android app's MessagesPage, including the 15-second refresh.
 */
export default function MessagesPage() {
  const t = useT();
  const navigate = useNavigate();
  const account = useProfile((s) => s.account);
  const clearAccount = useProfile((s) => s.clearAccount);
  const session = account?.session ?? null;

  const [chats, setChats] = useState<ChatPreview[] | null>(null);
  const [picking, setPicking] = useState(false);
  const [friends, setFriends] = useState<Friend[]>([]);
  const [loading, setLoading] = useState(true);
  const [problem, setProblem] = useState<string | null>(null);

  const load = useCallback(
    async (quiet: boolean) => {
      if (!session) return;
      if (!quiet) setLoading(true);
      try {
        setChats(await getChats(session));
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

  // Asked again every 15 seconds, as on the phone.
  useEffect(() => {
    if (!session) return;
    const timer = window.setInterval(() => void load(true), 15_000);
    return () => window.clearInterval(timer);
  }, [session, load]);

  useEffect(() => {
    if (!picking || !session) return;
    let cancelled = false;
    void getFriends(session)
      .then((rows) => {
        if (!cancelled) setFriends(rows);
      })
      .catch(() => {
        if (!cancelled) setFriends([]);
      });
    return () => {
      cancelled = true;
    };
  }, [picking, session]);

  return (
    <div className="mx-(--body-gutter) pb-24">
      <PageHeader title={t.social.messagesTitle} />
      {!account ? (
        <SocialSignInPrompt />
      ) : (
        <div className="mx-auto mt-5 max-w-[640px]">
          <div className="flex justify-end">
            <button
              className="rounded-pill bg-key px-4 py-2 type-body-emphasized text-white hover:brightness-[1.08]"
              onClick={() => setPicking((v) => !v)}
            >
              {t.social.newConversation}
            </button>
          </div>
          {picking && (
            <div className="mt-4">
              <p className="type-body-emphasized text-key">{t.social.newConversation}</p>
              {friends.length === 0 ? (
                <p className="mt-2 type-body text-secondary">{t.social.empty}</p>
              ) : (
                <ul className="mt-2">
                  {friends.map((f) => (
                    <li key={f.handle}>
                      <button
                        className="flex w-full items-center gap-3 rounded-[10px] px-1 py-2 text-start hover:bg-quinary"
                        onClick={() => {
                          setPicking(false);
                          navigate(`/chat/${f.handle}`);
                        }}
                      >
                        <SocialAvatar src={f.avatar} name={f.name || f.handle} size={50} />
                        <span className="min-w-0 flex-1">
                          <span className="block truncate type-title-3-emphasized">{f.name || `@${f.handle}`}</span>
                          <span className="block truncate type-callout text-secondary">@{f.handle}</span>
                        </span>
                      </button>
                    </li>
                  ))}
                </ul>
              )}
            </div>
          )}
          {problem && <p className="mt-4 type-body text-red">{problem}</p>}
          {loading ? (
            <p className="mt-8 type-body text-secondary">{t.common.loading}</p>
          ) : chats?.length === 0 && !picking ? (
            <p className="mt-8 type-body text-secondary">{t.social.messagesEmpty}</p>
          ) : (
            <ul className="mt-4">
              {chats?.map((chat) => {
                const who = chat.with;
                return (
                  <li key={who.handle}>
                    <button
                      className="flex w-full items-center gap-3 rounded-[10px] px-1 py-2 text-start hover:bg-quinary"
                      onClick={() => navigate(`/chat/${who.handle}`)}
                    >
                      <SocialAvatar src={who.avatar} name={who.name || who.handle} size={50} />
                      <span className="min-w-0 flex-1">
                        <span className="block truncate type-title-3-emphasized">{who.name || `@${who.handle}`}</span>
                        <span
                          className={`block truncate type-body ${chat.unread > 0 ? 'text-primary' : 'text-secondary'}`}
                        >
                          {previewText(chat, t)}
                        </span>
                      </span>
                      {chat.unread > 0 && (
                        <span
                          className="grid min-w-6 flex-none place-items-center rounded-full bg-key px-2 py-0.5 type-subhead-emphasized text-white"
                          aria-label={`${chat.unread}`}
                        >
                          {chat.unread}
                        </span>
                      )}
                    </button>
                  </li>
                );
              })}
            </ul>
          )}
        </div>
      )}
    </div>
  );
}
