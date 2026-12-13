import { Plus, Send, Trash2 } from 'lucide-react';
import { useCallback, useEffect, useRef, useState } from 'react';
import { useNavigate, useParams } from 'react-router';
import { PageHeader } from '@/components/PageHeader';
import { playTrack } from '@/components/music/play';
import { useSearch } from '@/data/music/queries';
import type { MusicItem } from '@/data/music/types';
import { me } from '@/data/profile/client';
import {
  deleteMessage,
  getThread,
  sendMessage,
  type ChatMessage,
  type NowPlayingTrack,
  type SharedPlaylist,
} from '@/data/profile/social';
import { useProfile } from '@/data/profile/store';
import { ProfileHttpError } from '@/data/profile/types';
import { useT } from '@/i18n';
import { usePlayer } from '@/state/player';
import { SocialAvatar, SocialSignInPrompt } from './socialShared';

/** A shared song as a playable item. */
function songToItem(song: NowPlayingTrack): MusicItem {
  return {
    kind: 'song',
    id: song.id,
    title: song.title,
    subtitle: song.artist,
    artists: song.artist ? [{ name: song.artist, id: null }] : [],
    album: null,
    durationSec: null,
    explicit: false,
    thumbnail: song.artwork || null,
    wide: false,
  };
}

type AttachPanel = 'song' | 'playlist' | null;

/**
 * One conversation: the person at the top, bubbles in between (songs and
 * playlists as cards that play or open), and the box to write in. Mirrors
 * the Android app's ChatPage: the whole recent thread is re-asked every
 * 4 seconds, so a message deleted on either side goes from both.
 */
export default function ChatPage() {
  const t = useT();
  const { handle } = useParams();
  const peer = (handle ?? '').replace(/^@/, '');
  const navigate = useNavigate();
  const account = useProfile((s) => s.account);
  const clearAccount = useProfile((s) => s.clearAccount);
  const session = account?.session ?? null;

  const [messages, setMessages] = useState<ChatMessage[]>([]);
  const [who, setWho] = useState<{ handle: string; name: string; avatar: string } | null>(null);
  const [canSend, setCanSend] = useState(true);
  const [loading, setLoading] = useState(true);
  const [problem, setProblem] = useState<string | null>(null);
  const [draft, setDraft] = useState('');
  const [sending, setSending] = useState(false);
  const [failed, setFailed] = useState(false);
  const [attach, setAttach] = useState<AttachPanel>(null);
  const [confirmDelete, setConfirmDelete] = useState<number | null>(null);
  const bottomRef = useRef<HTMLDivElement | null>(null);
  const scrolledOnce = useRef(false);

  const load = useCallback(async () => {
    if (!session || !peer) return;
    try {
      const thread = await getThread(session, peer, 0);
      setWho(thread.with);
      setCanSend(thread.can_send);
      setMessages((prev) => {
        const next = thread.messages;
        if (next.length === prev.length && next.every((m, i) => m.id === prev[i]?.id)) return prev;
        return next;
      });
      setProblem(null);
    } catch (e) {
      if (e instanceof ProfileHttpError && e.status === 401) {
        clearAccount();
      } else {
        setProblem(t.social.error);
      }
    } finally {
      setLoading(false);
    }
  }, [session, peer, clearAccount, t.social.error]);

  useEffect(() => {
    setMessages([]);
    setWho(null);
    setLoading(true);
    scrolledOnce.current = false;
    void load();
    if (!session) return;
    const timer = window.setInterval(() => void load(), 4_000);
    return () => window.clearInterval(timer);
  }, [session, peer, load]);

  // New messages arrive at the bottom: keep the last one in view.
  useEffect(() => {
    if (messages.length === 0) return;
    bottomRef.current?.scrollIntoView({ behavior: scrolledOnce.current ? 'smooth' : 'auto' });
    scrolledOnce.current = true;
  }, [messages.length]);

  async function send(text: string, song?: NowPlayingTrack, playlist?: SharedPlaylist) {
    if (!session || sending) return;
    setSending(true);
    setFailed(false);
    try {
      const m = await sendMessage(session, peer, { text, song, playlist });
      setMessages((prev) => (prev.some((x) => x.id === m.id) ? prev : [...prev, m]));
      if (!song && !playlist) setDraft('');
      setAttach(null);
    } catch {
      setFailed(true);
    } finally {
      setSending(false);
    }
  }

  async function remove(id: number) {
    if (!session) return;
    setConfirmDelete(null);
    try {
      await deleteMessage(session, peer, id);
      setMessages((prev) => prev.filter((m) => m.id !== id));
    } catch {
      setFailed(true);
    }
  }

  return (
    <div className="mx-(--body-gutter) pb-24">
      <PageHeader title={who?.name || `@${peer}`} />
      {!account ? (
        <SocialSignInPrompt />
      ) : (
        <div className="mx-auto mt-5 max-w-[640px]">
          <button
            className="flex items-center gap-3 rounded-[10px] px-1 py-2 text-start hover:bg-quinary"
            onClick={() => navigate(`/profile/${peer}`)}
          >
            <SocialAvatar src={who?.avatar ?? ''} name={who?.name || peer} size={44} />
            <span>
              <span className="block type-title-2-emphasized">{who?.name || `@${peer}`}</span>
              <span className="block type-callout text-secondary">@{peer}</span>
            </span>
          </button>
          {problem && <p className="mt-4 type-body text-red">{problem}</p>}
          {loading ? (
            <p className="mt-8 type-body text-secondary">{t.common.loading}</p>
          ) : (
            <>
              <ul className="mt-4 flex flex-col gap-1.5">
                {messages.map((m) => (
                  <li key={m.id} className={`flex ${m.mine ? 'justify-end' : 'justify-start'}`}>
                    <div className={`max-w-[80%] rounded-[18px] px-3.5 py-2.5 ${m.mine ? 'bg-key text-white' : 'bg-quinary'}`}>
                      {m.song && (
                        <button
                          className="mb-1.5 flex w-full items-center gap-2.5 rounded-[12px] bg-black/25 p-2 text-start"
                          onClick={() => playTrack(songToItem(m.song!))}
                        >
                          {m.song.artwork ? (
                            <img
                              src={m.song.artwork}
                              alt=""
                              width={48}
                              height={48}
                              className="flex-none rounded-[6px] object-cover"
                              referrerPolicy="no-referrer"
                            />
                          ) : null}
                          <span className="min-w-0">
                            <span className="block truncate type-body-emphasized">{m.song.title}</span>
                            <span className="block truncate type-callout opacity-70">{m.song.artist}</span>
                          </span>
                        </button>
                      )}
                      {m.playlist && (
                        <button
                          className="mb-1.5 flex w-full items-center gap-2.5 rounded-[12px] bg-black/25 p-2 text-start"
                          onClick={() => navigate(`/playlist/${encodeURIComponent(m.playlist!.id)}`)}
                        >
                          {m.playlist.cover ? (
                            <img
                              src={m.playlist.cover}
                              alt=""
                              width={48}
                              height={48}
                              className="flex-none rounded-[6px] object-cover"
                              referrerPolicy="no-referrer"
                            />
                          ) : (
                            <span
                              className="grid size-12 flex-none place-items-center rounded-[6px] bg-white/20 type-title-3-emphasized"
                              aria-hidden="true"
                            >
                              {m.playlist.title.slice(0, 1).toUpperCase()}
                            </span>
                          )}
                          <span className="min-w-0">
                            <span className="block truncate type-body-emphasized">{m.playlist.title}</span>
                            <span className="block truncate type-callout opacity-70">@{m.playlist.owner}</span>
                          </span>
                        </button>
                      )}
                      {m.text ? <p className="type-body [overflow-wrap:anywhere]">{m.text}</p> : null}
                      {m.mine && (
                        <span className="mt-1 flex justify-end">
                          {confirmDelete === m.id ? (
                            <span className="flex items-center gap-2 type-callout">
                              <span>{t.social.deleteTitle}</span>
                              <button className="font-semibold underline" onClick={() => void remove(m.id)}>
                                {t.social.delete}
                              </button>
                              <button className="underline" onClick={() => setConfirmDelete(null)}>
                                {t.social.cancel}
                              </button>
                            </span>
                          ) : (
                            <button
                              className="opacity-60 hover:opacity-100"
                              aria-label={t.social.delete}
                              onClick={() => setConfirmDelete(m.id)}
                            >
                              <Trash2 size={14} />
                            </button>
                          )}
                        </span>
                      )}
                    </div>
                  </li>
                ))}
              </ul>
              <div ref={bottomRef} />
              {failed && <p className="mt-3 type-body text-red">{t.social.error}</p>}
              {!canSend ? (
                <p className="mt-6 type-body text-secondary">{t.social.cantSend}</p>
              ) : (
                <>
                  {attach === 'song' && <SongPicker onPick={(song) => void send('', song)} onClose={() => setAttach(null)} />}
                  {attach === 'playlist' && (
                    <PlaylistPicker onPick={(playlist) => void send('', undefined, playlist)} onClose={() => setAttach(null)} />
                  )}
                  <div className="mt-4 flex items-center gap-2 rounded-pill bg-quinary py-1.5 pr-1.5 pl-4">
                    <input
                      className="min-w-0 flex-1 bg-transparent type-body outline-none placeholder:text-secondary"
                      value={draft}
                      maxLength={1000}
                      placeholder={t.social.messageHint}
                      aria-label={t.social.messageHint}
                      onChange={(e) => setDraft(e.target.value.slice(0, 1000))}
                      onKeyDown={(e) => {
                        if (e.key === 'Enter' && draft.trim() && !sending) {
                          e.preventDefault();
                          void send(draft.trim());
                        }
                      }}
                    />
                    {draft.trim() ? (
                      <button
                        className="grid size-10 flex-none place-items-center rounded-full bg-key text-white disabled:opacity-60"
                        disabled={sending}
                        aria-label={t.social.send}
                        onClick={() => void send(draft.trim())}
                      >
                        <Send size={18} />
                      </button>
                    ) : (
                      <>
                        <button
                          className="grid size-10 flex-none place-items-center rounded-full text-primary hover:bg-quaternary"
                          aria-label={t.social.shareSong}
                          onClick={() => setAttach(attach === 'song' ? null : 'song')}
                        >
                          <Plus size={20} />
                        </button>
                        <button
                          className="grid size-10 flex-none place-items-center rounded-full text-primary hover:bg-quaternary"
                          aria-label={t.social.sharePlaylist}
                          onClick={() => setAttach(attach === 'playlist' ? null : 'playlist')}
                        >
                          <span className="type-title-3-emphasized" aria-hidden="true">
                            ≡
                          </span>
                        </button>
                      </>
                    )}
                  </div>
                </>
              )}
            </>
          )}
        </div>
      )}
    </div>
  );
}

/** Find a song to send: what's playing now, plus search. */
function SongPicker({ onPick, onClose }: { onPick: (song: NowPlayingTrack) => void; onClose: () => void }) {
  const t = useT();
  const [query, setQuery] = useState('');
  const search = useSearch(query);
  const nowPlaying = usePlayer((s) => s.nowPlaying);
  const songs = (search.data?.songs ?? []).slice(0, 6);

  return (
    <div className="mt-4 rounded-[10px] bg-quinary p-3">
      <div className="flex items-center justify-between">
        <p className="type-body-emphasized">{t.social.shareSong}</p>
        <button className="type-body text-secondary hover:text-primary" onClick={onClose}>
          {t.common.close}
        </button>
      </div>
      {nowPlaying && (
        <button
          className="mt-2 flex w-full items-center gap-3 rounded-[10px] px-1 py-2 text-start hover:bg-quaternary"
          onClick={() =>
            onPick({
              id: nowPlaying.videoId,
              title: nowPlaying.title,
              artist: nowPlaying.artist,
              artwork: nowPlaying.artworkUrl ?? '',
            })
          }
        >
          {nowPlaying.artworkUrl ? (
            <img
              src={nowPlaying.artworkUrl}
              alt=""
              width={48}
              height={48}
              className="flex-none rounded-[6px] object-cover"
              referrerPolicy="no-referrer"
            />
          ) : null}
          <span className="min-w-0">
            <span className="block truncate type-body-emphasized">{nowPlaying.title}</span>
            <span className="block truncate type-callout text-secondary">
              {nowPlaying.artist} · {t.social.listeningNow}
            </span>
          </span>
        </button>
      )}
      <input
        className="mt-2 w-full rounded-[8px] bg-quaternary px-2.5 py-2 type-body outline-none placeholder:text-secondary"
        value={query}
        placeholder={t.social.searchSongs}
        aria-label={t.social.searchSongs}
        onChange={(e) => setQuery(e.target.value)}
      />
      <ul className="mt-1">
        {songs.map((item) => (
          <li key={item.id}>
            <button
              className="flex w-full items-center gap-3 rounded-[10px] px-1 py-2 text-start hover:bg-quaternary"
              onClick={() =>
                onPick({
                  id: item.id,
                  title: item.title,
                  artist: item.artists.map((a) => a.name).join(', '),
                  artwork: item.thumbnail ?? '',
                })
              }
            >
              {item.thumbnail ? (
                <img
                  src={item.thumbnail}
                  alt=""
                  width={48}
                  height={48}
                  className="flex-none rounded-[6px] object-cover"
                  referrerPolicy="no-referrer"
                />
              ) : null}
              <span className="min-w-0">
                <span className="block truncate type-body-emphasized">{item.title}</span>
                <span className="block truncate type-callout text-secondary">
                  {item.artists.map((a) => a.name).join(', ')}
                </span>
              </span>
            </button>
          </li>
        ))}
      </ul>
    </div>
  );
}

/** Send one of your public playlists. */
function PlaylistPicker({
  onPick,
  onClose,
}: {
  onPick: (playlist: SharedPlaylist) => void;
  onClose: () => void;
}) {
  const t = useT();
  const account = useProfile((s) => s.account);
  const session = account?.session ?? null;
  const [playlists, setPlaylists] = useState<{ id: string; title: string; cover: string }[]>([]);
  const [loaded, setLoaded] = useState(false);

  useEffect(() => {
    if (!session) return;
    let cancelled = false;
    void me(session)
      .then((view) => {
        if (!cancelled) {
          setPlaylists(view.playlists);
          setLoaded(true);
        }
      })
      .catch(() => {
        if (!cancelled) setLoaded(true);
      });
    return () => {
      cancelled = true;
    };
  }, [session]);

  const owner = account?.handle ?? '';

  return (
    <div className="mt-4 rounded-[10px] bg-quinary p-3">
      <div className="flex items-center justify-between">
        <p className="type-body-emphasized">{t.social.sharePlaylist}</p>
        <button className="type-body text-secondary hover:text-primary" onClick={onClose}>
          {t.common.close}
        </button>
      </div>
      {!loaded ? (
        <p className="mt-2 type-body text-secondary">{t.common.loading}</p>
      ) : playlists.length === 0 || !owner ? (
        <p className="mt-2 type-body text-secondary">{t.social.nothingToShare}</p>
      ) : (
        <ul className="mt-1">
          {playlists.map((p) => (
            <li key={p.id}>
              <button
                className="flex w-full items-center gap-3 rounded-[10px] px-1 py-2 text-start hover:bg-quaternary"
                onClick={() =>
                  onPick({
                    owner,
                    id: p.id,
                    title: p.title,
                    cover: p.cover.startsWith('https://') ? p.cover : '',
                  })
                }
              >
                {p.cover ? (
                  <img
                    src={p.cover}
                    alt=""
                    width={48}
                    height={48}
                    className="flex-none rounded-[6px] object-cover"
                    referrerPolicy="no-referrer"
                    onError={(e) => {
                      // A dead cover (like the expired YouTube thumbnail) hides
                      // the row's image instead of showing a broken tile.
                      (e.currentTarget as HTMLImageElement).style.display = 'none';
                    }}
                  />
                ) : null}
                <span className="min-w-0">
                  <span className="block truncate type-body-emphasized">{p.title}</span>
                </span>
              </button>
            </li>
          ))}
        </ul>
      )}
    </div>
  );
}
