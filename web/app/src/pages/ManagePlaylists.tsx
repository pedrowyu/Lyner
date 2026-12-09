import { Camera, Globe, Lock, Pencil, Plus, Search, X } from 'lucide-react';
import { useEffect, useRef, useState } from 'react';
import { EmptyState, LoadError, NeedsExtension } from '@/components/music/States';
import { searchSongs } from '@/data/music/api';
import { useLibraryPlaylists, useSignedIn, useYouTubeReady } from '@/data/music/queries';
import type { MusicItem, Track } from '@/data/music/types';
import { useYtAuth } from '@/extension/useYtAuth';
import { useT } from '@/i18n';
import { fileToProfileImage } from '@/data/profile/image';
import {
  fetchCoverAsDataUrl,
  getPublicPlaylist,
  loadYouTubePlaylist,
  MAX_PUBLIC_TRACKS,
  publicId,
  publishPlaylist,
  safeArtwork,
  toPublicTracks,
  unpublishPlaylist,
} from '@/data/profile/playlists';
import type { ProfileView, PublicPlaylistDetail, PublicTrack } from '@/data/profile/types';
import { PlaylistCover } from './ProfilePage';

/**
 * Managing the public playlists on my profile: which of my YouTube
 * playlists are public, with what cover and which songs. Everything here
 * edits the public copy the server keeps — the YouTube playlist itself is
 * never touched. Mirrors the Android app's ManagePlaylists screen.
 */
export default function ManagePlaylists({
  view,
  session,
  onChanged,
}: {
  view: ProfileView;
  session: string;
  onChanged: () => void;
}) {
  const [editingId, setEditingId] = useState<string | null>(null);
  const editing = editingId ? view.playlists.find((p) => p.id === editingId) ?? null : null;
  if (editingId && editing && view.handle) {
    return (
      <EditPublicPlaylist
        summary={editing}
        handle={view.handle}
        session={session}
        onBack={() => setEditingId(null)}
        onSaved={() => {
          setEditingId(null);
          onChanged();
        }}
      />
    );
  }
  return <ManageList view={view} session={session} onChanged={onChanged} onEdit={setEditingId} />;
}

function ManageList({
  view,
  session,
  onChanged,
  onEdit,
}: {
  view: ProfileView;
  session: string;
  onChanged: () => void;
  onEdit: (id: string) => void;
}) {
  const t = useT();
  const { missing } = useYouTubeReady();
  const auth = useYtAuth();
  const signedIn = useSignedIn();
  const library = useLibraryPlaylists();
  const [published, setPublished] = useState<Set<string>>(() => new Set(view.playlists.map((p) => p.id)));
  const [busyId, setBusyId] = useState<string | null>(null);
  const [problem, setProblem] = useState<string | null>(null);

  useEffect(() => {
    setPublished(new Set(view.playlists.map((p) => p.id)));
  }, [view.playlists]);

  if (missing) return <NeedsExtension title={t.states.browseLibrary} />;
  if (auth.state === 'ready' && !signedIn) {
    return <EmptyState title={t.libraryPage.signInTitle} detail={t.libraryPage.signInDetail} />;
  }
  if (library.isError && !library.data) {
    return <LoadError error={library.error} onRetry={() => void library.refetch()} />;
  }
  if (!library.data) return <p className="mt-8 type-body text-secondary">{t.profile.loading}</p>;

  // My playlists, Souls and collaborative ones included; not Liked Music
  // (a like, not a playlist) and nothing only on this phone — as on Android.
  const own = library.data.filter((item) => {
    const bare = item.id.replace(/^VL/, '');
    return (
      bare !== 'LM' &&
      !item.id.startsWith('local:') &&
      !item.id.startsWith('souls:') &&
      !item.id.startsWith('group:')
    );
  });

  async function toggle(item: MusicItem) {
    const id = publicId(item.id);
    const isPublic = published.has(id);
    if (busyId) return;
    setBusyId(id);
    setProblem(null);
    try {
      if (isPublic) {
        await unpublishPlaylist(session, id);
      } else {
        const yt = await loadYouTubePlaylist(id);
        const cover = safeArtwork(yt.thumbnail) || safeArtwork(yt.tracks[0]?.thumbnail) || '';
        await publishPlaylist(session, { id, title: item.title, cover, tracks: toPublicTracks(yt.tracks) });
      }
      setPublished((prev) => {
        const next = new Set(prev);
        if (isPublic) next.delete(id);
        else next.add(id);
        return next;
      });
      onChanged();
    } catch {
      setProblem(t.profile.error);
    } finally {
      setBusyId(null);
    }
  }

  return (
    <div className="mx-auto mt-6 max-w-[680px]">
      <h2 className="type-title-1-emphasized">{t.profile.manageTitle}</h2>
      <p className="mt-2 type-body text-secondary">{t.profile.manageBody}</p>
      {problem && <p className="mt-4 type-body text-red">{problem}</p>}
      {own.length === 0 ? (
        <p className="mt-4 type-body text-secondary">{t.profile.manageEmpty}</p>
      ) : (
        <ul className="mt-4">
          {own.map((item) => {
            const id = publicId(item.id);
            const isPublic = published.has(id);
            const busy = busyId === id;
            return (
              <li key={item.id} className="flex items-center gap-3 rounded-[10px] px-1 py-2">
                <PlaylistCover cover={item.thumbnail ?? ''} title={item.title} />
                <div className="min-w-0 flex-1">
                  <p className="truncate type-body-emphasized">{item.title}</p>
                  <p className="truncate type-callout text-secondary">{item.subtitle}</p>
                </div>
                {isPublic && (
                  <button
                    className="inline-flex h-9 flex-none items-center gap-2 rounded-pill border border-quaternary px-4 type-body-emphasized hover:bg-quinary disabled:opacity-60"
                    disabled={busy}
                    onClick={() => onEdit(id)}
                  >
                    <Pencil size={15} />
                    {t.profile.editPlaylist}
                  </button>
                )}
                <button
                  className="inline-flex h-9 flex-none items-center gap-2 rounded-pill border border-quaternary px-4 type-body-emphasized hover:bg-quinary disabled:opacity-60"
                  disabled={busy}
                  onClick={() => void toggle(item)}
                >
                  {isPublic ? <Globe size={15} /> : <Lock size={15} />}
                  {isPublic ? t.profile.public : t.profile.private}
                </button>
              </li>
            );
          })}
        </ul>
      )}
    </div>
  );
}

/** The public copy's tracks, as stored: enough to show and re-publish. */
function EditPublicPlaylist({
  summary,
  handle,
  session,
  onBack,
  onSaved,
}: {
  summary: { id: string; title: string; cover: string };
  handle: string;
  session: string;
  onBack: () => void;
  onSaved: () => void;
}) {
  const t = useT();
  const [detail, setDetail] = useState<PublicPlaylistDetail | null>(null);
  const [tracks, setTracks] = useState<PublicTrack[] | null>(null);
  const [loading, setLoading] = useState(true);
  const [busy, setBusy] = useState(false);
  const [problem, setProblem] = useState<string | null>(null);
  const [query, setQuery] = useState('');
  const [results, setResults] = useState<Track[]>([]);
  const [searching, setSearching] = useState(false);
  const [customImage, setCustomImage] = useState<string | null>(null);
  const [removeCustom, setRemoveCustom] = useState(false);
  const [coverFailed, setCoverFailed] = useState(false);
  const coverInput = useRef<HTMLInputElement>(null);

  useEffect(() => {
    let cancelled = false;
    getPublicPlaylist(handle, summary.id, session)
      .then((d) => {
        if (cancelled) return;
        setDetail(d);
        setTracks(d.tracks);
      })
      .catch(() => {
        if (!cancelled) setProblem(t.profile.error);
      })
      .finally(() => {
        if (!cancelled) setLoading(false);
      });
    return () => {
      cancelled = true;
    };
  }, [handle, summary.id, session, t.profile.error]);

  // Adding songs: search YouTube Music, debounced like FindPeople.
  useEffect(() => {
    if (query.trim().length < 2) {
      setResults([]);
      setSearching(false);
      return;
    }
    setSearching(true);
    const timer = window.setTimeout(() => {
      searchSongs(query)
        .then(setResults)
        .catch(() => setResults([]))
        .finally(() => setSearching(false));
    }, 300);
    return () => window.clearTimeout(timer);
  }, [query]);

  const isCustomCover = !!detail && detail.cover.includes('/api/profiles/img/');
  const atCap = !!tracks && tracks.length >= MAX_PUBLIC_TRACKS;

  async function pickCover(file: File | undefined) {
    if (!file) return;
    setBusy(true);
    setProblem(null);
    try {
      setCustomImage(await fileToProfileImage(file, 'cover'));
      setRemoveCustom(false);
    } catch {
      setProblem(t.profile.error);
    } finally {
      setBusy(false);
    }
  }

  function addTrack(track: Track) {
    if (!tracks || atCap) return;
    const [mapped] = toPublicTracks([track]);
    if (!mapped || tracks.some((x) => x.id === mapped.id)) return;
    setTracks([...tracks, mapped]);
  }

  async function save() {
    if (!detail || !tracks || busy) return;
    setBusy(true);
    setProblem(null);
    try {
      // Publishing without an `image` deletes the stored custom cover, so
      // a playlist that already has one sends its picture back unchanged.
      let image: string | undefined;
      let cover = detail.cover;
      if (customImage) {
        image = customImage;
        cover = '';
      } else if (removeCustom) {
        image = '';
        cover = '';
      } else if (isCustomCover) {
        image = await fetchCoverAsDataUrl(detail.cover);
        cover = '';
      }
      await publishPlaylist(session, { id: detail.id, title: detail.title, cover, tracks });
      onSaved();
    } catch {
      setProblem(t.profile.error);
    } finally {
      setBusy(false);
    }
  }

  if (loading) return <p className="mt-8 type-body text-secondary">{t.profile.loading}</p>;

  return (
    <div className="mx-auto mt-6 max-w-[680px]">
      <h2 className="type-title-1-emphasized">{t.profile.editPlaylist}</h2>
      <p className="mt-2 type-body text-secondary">{t.profile.editBody}</p>
      {problem && <p className="mt-4 type-body text-red">{problem}</p>}
      {detail && tracks && (
        <>
          <div className="mt-6 flex items-center gap-4">
            <button
              className="relative block size-28 flex-none overflow-hidden rounded-[12px] disabled:opacity-60"
              disabled={busy}
              onClick={() => coverInput.current?.click()}
              aria-label={t.profile.changeCover}
            >
              {customImage ? (
                <img src={customImage} alt="" className="h-full w-full object-cover" />
              ) : removeCustom || !detail.cover || coverFailed ? (
                <span
                  className="grid h-full w-full place-items-center bg-key text-white type-title-1-emphasized"
                  aria-hidden="true"
                >
                  {detail.title.slice(0, 1).toUpperCase()}
                </span>
              ) : (
                <img
                  src={detail.cover}
                  alt=""
                  className="h-full w-full object-cover"
                  referrerPolicy="no-referrer"
                  onError={() => setCoverFailed(true)}
                />
              )}
              <span className="absolute inset-0 grid place-items-center text-white hover:bg-black/30">
                <Camera size={24} />
              </span>
            </button>
            <div className="min-w-0">
              <p className="truncate type-title-2-emphasized">{detail.title}</p>
              <p className="type-body text-secondary">{t.profile.songs(tracks.length)}</p>
              <div className="mt-2 flex flex-wrap gap-4">
                <button
                  className="type-body text-key hover:underline disabled:opacity-60"
                  disabled={busy}
                  onClick={() => coverInput.current?.click()}
                >
                  {t.profile.changeCover}
                </button>
                {isCustomCover && !customImage && !removeCustom && (
                  <button
                    className="type-body text-key hover:underline disabled:opacity-60"
                    disabled={busy}
                    onClick={() => setRemoveCustom(true)}
                  >
                    {t.profile.removeCover}
                  </button>
                )}
              </div>
            </div>
          </div>
          <input
            ref={coverInput}
            type="file"
            accept="image/*"
            className="hidden"
            onChange={(e) => {
              void pickCover(e.target.files?.[0]);
              e.target.value = '';
            }}
          />
          <h3 className="mt-8 type-title-2-emphasized">{t.profile.songs(tracks.length)}</h3>
          {tracks.length === 0 ? (
            <p className="mt-2 type-body text-secondary">{t.profile.noSongs}</p>
          ) : (
            <ul className="mt-2">
              {tracks.map((track) => (
                <li key={track.id} className="flex items-center gap-3 rounded-[10px] px-1 py-2">
                  <PlaylistCover cover={track.artwork} title={track.title} />
                  <div className="min-w-0 flex-1">
                    <p className="truncate type-body-emphasized">{track.title}</p>
                    <p className="truncate type-callout text-secondary">{track.artist}</p>
                  </div>
                  <button
                    className="flex-none rounded-full p-2 text-secondary hover:bg-quinary disabled:opacity-60"
                    disabled={busy}
                    onClick={() => setTracks(tracks.filter((x) => x.id !== track.id))}
                    aria-label={t.profile.removeSong}
                  >
                    <X size={18} />
                  </button>
                </li>
              ))}
            </ul>
          )}
          <h3 className="mt-8 type-title-2-emphasized">{t.profile.addSongs}</h3>
          <div className="mt-2 flex items-center gap-2 rounded-[10px] bg-quinary px-4">
            <Search size={18} className="flex-none text-secondary" />
            <input
              className="min-w-0 flex-1 bg-transparent py-3 type-body outline-none"
              value={query}
              onChange={(e) => setQuery(e.target.value.slice(0, 100))}
              placeholder={t.profile.addSongsPlaceholder}
              disabled={busy}
              autoCapitalize="off"
              autoCorrect="off"
              spellCheck={false}
            />
          </div>
          {atCap && <p className="mt-2 type-body text-secondary">{t.profile.maxSongs}</p>}
          {searching ? (
            <p className="mt-4 type-body text-secondary">{t.profile.searching}</p>
          ) : query.trim().length >= 2 && results.length === 0 ? (
            <p className="mt-4 type-body text-secondary">{t.profile.noResults}</p>
          ) : (
            <ul className="mt-2">
              {results.map((result) => {
                const already = tracks.some((x) => x.id === result.videoId);
                return (
                  <li key={result.videoId} className="flex items-center gap-3 rounded-[10px] px-1 py-2">
                    <PlaylistCover cover={result.thumbnail ?? ''} title={result.title} />
                    <div className="min-w-0 flex-1">
                      <p className="truncate type-body-emphasized">{result.title}</p>
                      <p className="truncate type-callout text-secondary">
                        {result.artists.map((a) => a.name).join(', ')}
                      </p>
                    </div>
                    <button
                      className="flex-none rounded-full p-2 text-key hover:bg-quinary disabled:opacity-60"
                      disabled={busy || already || atCap}
                      onClick={() => addTrack(result)}
                      aria-label={t.profile.addSongs}
                    >
                      <Plus size={18} />
                    </button>
                  </li>
                );
              })}
            </ul>
          )}
          <div className="mt-8 flex gap-3">
            <button
              className="h-13 flex-1 rounded-pill bg-key py-3 type-[700_17px/22px] text-white hover:brightness-[1.08] disabled:opacity-60"
              disabled={busy}
              onClick={() => void save()}
            >
              {t.profile.save}
            </button>
            <button
              className="h-13 rounded-pill border border-quaternary px-6 py-3 type-[700_17px/22px] hover:bg-quinary disabled:opacity-60"
              disabled={busy}
              onClick={onBack}
            >
              {t.common.back}
            </button>
          </div>
        </>
      )}
    </div>
  );
}
