import { Camera, ChevronLeft, ChevronRight, ListMusic, Pencil, Search, Share2 } from 'lucide-react';
import { useCallback, useEffect, useRef, useState } from 'react';
import { useNavigate, useParams } from 'react-router';
import { PageHeader } from '@/components/PageHeader';
import {
  followProfile,
  getPeople,
  getProfile,
  me,
  searchPeople,
  setProfileImage,
  signIn,
  signOut,
  updateProfile,
} from '@/data/profile/client';
import { googleSignInConfigured, requestGoogleToken } from '@/data/profile/googleAuth';
import { fileToProfileImage } from '@/data/profile/image';
import { useProfile } from '@/data/profile/store';
import { ProfileHttpError, type PersonSummary, type ProfileView } from '@/data/profile/types';
import { useT } from '@/i18n';
import ManagePlaylists from './ManagePlaylists';

type SubPage =
  | { kind: 'view' }
  | { kind: 'edit' }
  | { kind: 'find' }
  | { kind: 'manage' }
  | { kind: 'people'; which: 'followers' | 'following' };

/** A handle as typed: lowercase, only the characters the server allows. */
function cleanHandle(value: string): string {
  return value
    .toLowerCase()
    .replace(/[^a-z0-9_.]/g, '')
    .slice(0, 20);
}

function Avatar({ src, name, size }: { src: string; name: string; size: number }) {
  return src ? (
    <img src={src} alt="" width={size} height={size} className="rounded-full object-cover" referrerPolicy="no-referrer" />
  ) : (
    <span
      className="grid flex-none place-items-center rounded-full bg-key text-white type-title-2-emphasized"
      style={{ width: size, height: size }}
      aria-hidden="true"
    >
      {name.slice(0, 1).toUpperCase()}
    </span>
  );
}

/**
 * A public playlist's cover. The cover URL the server stores is a YouTube
 * `studio_square_thumbnail` whose signed `rs=` token expires, so the image
 * 404s (verified live); a failed load falls back to the same initial tile
 * the avatar uses, so the row never renders blank.
 */
export function PlaylistCover({ cover, title }: { cover: string; title: string }) {
  const [failed, setFailed] = useState(false);
  if (!cover || failed) {
    return (
      <span
        className="grid size-14 flex-none place-items-center rounded-[8px] bg-key text-white type-title-2-emphasized"
        aria-hidden="true"
      >
        {title.slice(0, 1).toUpperCase()}
      </span>
    );
  }
  return (
    <img
      src={cover}
      alt=""
      width={56}
      height={56}
      className="rounded-[8px] object-cover"
      referrerPolicy="no-referrer"
      onError={() => setFailed(true)}
    />
  );
}

/**
 * Lyner profiles, the way the Android app draws them: a banner, the photo
 * over its edge, the name and @handle, a bio, followers and following, and
 * the playlists chosen to be public. Signed in with the Google account;
 * the YouTube sign-in (AccountButton) stays separate from this one.
 */
export default function ProfilePage() {
  const t = useT();
  const { handle: routeHandle } = useParams();
  const handle = routeHandle?.replace(/^@/, '') ?? null;
  const navigate = useNavigate();
  const account = useProfile((s) => s.account);
  const setAccount = useProfile((s) => s.setAccount);
  const updateAccount = useProfile((s) => s.updateAccount);
  const clearAccount = useProfile((s) => s.clearAccount);

  const [view, setView] = useState<ProfileView | null>(null);
  const [loading, setLoading] = useState(false);
  const [missing, setMissing] = useState(false);
  const [busy, setBusy] = useState(false);
  const [problem, setProblem] = useState<string | null>(null);
  const [sub, setSub] = useState<SubPage>({ kind: 'view' });
  const [copied, setCopied] = useState(false);
  const session = account?.session ?? null;
  const mine = !handle || handle === account?.handle;

  const load = useCallback(
    async (quiet: boolean) => {
      if (!quiet) {
        setLoading(true);
        setMissing(false);
      }
      setProblem(null);
      try {
        let next: ProfileView;
        if (!handle) {
          if (!session) {
            setView(null);
            return;
          }
          next = await me(session);
        } else {
          next = await getProfile(handle, session);
        }
        setView(next);
        if (!handle) {
          updateAccount({ id: next.id, handle: next.handle, name: next.name, avatar: next.avatar });
        }
      } catch (e) {
        if (e instanceof ProfileHttpError && e.status === 401 && session) {
          // The session expired or was revoked: sign out quietly.
          clearAccount();
          setView(null);
        } else if (e instanceof ProfileHttpError && e.status === 404) {
          setMissing(true);
          setView(null);
        } else {
          setProblem(t.profile.error);
        }
      } finally {
        if (!quiet) setLoading(false);
      }
    },
    [handle, session, clearAccount, updateAccount, t.profile.error],
  );

  useEffect(() => {
    setSub({ kind: 'view' });
    setView(null);
    void load(false);
  }, [handle, load]);

  // "Listening now" under the counts: asked again every 20 seconds, as on
  // the phone (the server only keeps a report for 15 minutes).
  useEffect(() => {
    if (!view || sub.kind !== 'view') return;
    const timer = window.setInterval(() => void load(true), 20_000);
    return () => window.clearInterval(timer);
  }, [view, sub.kind, load]);

  async function run(block: () => Promise<void>) {
    if (busy) return;
    setBusy(true);
    setProblem(null);
    try {
      await block();
    } catch (e) {
      if (e instanceof ProfileHttpError) {
        if (e.status === 401 && session) {
          clearAccount();
          setView(null);
        } else if (e.status === 409) setProblem(t.profile.handleTaken);
        else if (e.status === 422) setProblem(t.profile.invalid);
        else setProblem(t.profile.error);
      } else {
        setProblem(t.profile.error);
      }
    } finally {
      setBusy(false);
    }
  }

  async function signInWithGoogle() {
    await run(async () => {
      const googleToken = await requestGoogleToken();
      const { session: newSession, profile } = await signIn(googleToken);
      setAccount({
        session: newSession,
        id: profile.id,
        handle: profile.handle,
        name: profile.name,
        avatar: profile.avatar,
      });
      setView(profile);
      setSub({ kind: 'view' });
    });
  }

  async function signOutHere() {
    if (!account) return;
    const old = account.session;
    await run(async () => {
      try {
        await signOut(old);
      } catch {
        // The server already forgot the session, or is unreachable: the
        // local copy is gone either way.
      }
      clearAccount();
      setView(null);
      setSub({ kind: 'view' });
    });
  }

  async function toggleFollow() {
    if (!view?.handle || !session) return;
    const want = !view.following_them;
    await run(async () => {
      setView(await followProfile(view.handle!, want, session));
    });
  }

  async function copyLink() {
    if (!view?.handle) return;
    try {
      await navigator.clipboard.writeText(`https://lyner.pages.dev/@${view.handle}`);
      setCopied(true);
      window.setTimeout(() => setCopied(false), 2000);
    } catch {
      // Clipboard unavailable (insecure context): nothing to show.
    }
  }

  const needsHandle = !!account && !account.handle && view?.handle == null && sub.kind === 'view';

  return (
    <div className="mx-(--body-gutter) pb-24">
      <PageHeader title={t.profile.title} />
      {sub.kind !== 'view' && (
        <button
          className="mt-4 inline-flex items-center gap-1 type-body-reduced text-secondary hover:text-primary"
          onClick={() => setSub({ kind: 'view' })}
        >
          <ChevronLeft size={16} />
          {t.common.back}
        </button>
      )}
      {problem && <p className="mt-4 type-body text-red">{problem}</p>}
      {loading ? (
        <p className="mt-8 type-body text-secondary">{t.profile.loading}</p>
      ) : missing ? (
        <p className="mt-8 type-body text-secondary">{t.profile.notFound}</p>
      ) : sub.kind === 'manage' && view && account ? (
        <ManagePlaylists view={view} session={account.session} onChanged={() => void load(true)} />
      ) : sub.kind === 'edit' && view && account ? (
        <EditProfile
          view={view}
          busy={busy}
          run={run}
          onDone={(next) => {
            setView(next);
            updateAccount({ handle: next.handle, name: next.name, avatar: next.avatar });
            setSub({ kind: 'view' });
          }}
        />
      ) : sub.kind === 'find' ? (
        <FindPeople onOpen={(h) => navigate(`/profile/${h}`)} />
      ) : sub.kind === 'people' && view?.handle ? (
        <PeopleList handle={view.handle} which={sub.which} onOpen={(h) => navigate(`/profile/${h}`)} />
      ) : !account && !handle ? (
        <SignInCard busy={busy} onSignIn={() => void signInWithGoogle()} />
      ) : needsHandle && account ? (
        <ClaimHandle
          accountName={account.name}
          busy={busy}
          onSave={async (handleValue, name) => {
            await run(async () => {
              const next = await updateProfile(account.session, { handle: handleValue, name, bio: '' });
              updateAccount({ handle: next.handle, name: next.name, avatar: next.avatar });
              setView(next);
            });
          }}
        />
      ) : view ? (
        <ProfileView
          view={view}
          mine={mine}
          signedIn={!!account}
          busy={busy}
          copied={copied}
          onEdit={() => setSub({ kind: 'edit' })}
          onFind={() => setSub({ kind: 'find' })}
          onManage={() => setSub({ kind: 'manage' })}
          onPeople={(which) => setSub({ kind: 'people', which })}
          onFollow={() => void toggleFollow()}
          onSignIn={() => navigate('/profile')}
          onCopyLink={() => void copyLink()}
          onSignOut={() => void signOutHere()}
          onOpenPlaylist={(id) => navigate(`/playlist/${encodeURIComponent(id)}`)}
        />
      ) : null}
    </div>
  );
}

function SignInCard({ busy, onSignIn }: { busy: boolean; onSignIn: () => void }) {
  const t = useT();
  const configured = googleSignInConfigured();
  return (
    <div className="mx-auto mt-6 max-w-[640px]">
      <p className="type-[800_52px/56px] text-key">lyner.</p>
      <h2 className="mt-4 type-title-1-emphasized">{t.profile.signInTitle}</h2>
      <p className="mt-2 type-body text-secondary">{t.profile.signInBody}</p>
      {configured ? (
        <button
          className="mt-6 h-14 w-full rounded-pill bg-key type-[700_18px/24px] text-white hover:brightness-[1.08] disabled:opacity-60"
          disabled={busy}
          onClick={onSignIn}
        >
          {t.profile.signInGoogle}
        </button>
      ) : (
        <div className="mt-6 rounded-[10px] bg-quinary p-4">
          <p className="type-body-emphasized">{t.profile.signInNotConfigured}</p>
          <p className="mt-1 type-body text-secondary">{t.profile.signInNotConfiguredDetail}</p>
        </div>
      )}
    </div>
  );
}

function ClaimHandle({
  accountName,
  busy,
  onSave,
}: {
  accountName: string;
  busy: boolean;
  onSave: (handle: string, name: string) => Promise<void>;
}) {
  const t = useT();
  const [handle, setHandle] = useState('');
  const [name, setName] = useState(accountName);
  return (
    <div className="mx-auto mt-6 max-w-[640px]">
      <h2 className="type-title-1-emphasized">{t.profile.claimTitle}</h2>
      <p className="mt-2 type-body text-secondary">{t.profile.claimBody}</p>
      <label className="mt-6 block type-callout-emphasized text-secondary">{t.profile.handle}</label>
      <div className="mt-1 flex items-center rounded-[10px] bg-quinary px-4">
        <span className="type-body text-secondary">@</span>
        <input
          className="min-w-0 flex-1 bg-transparent py-3 type-body outline-none"
          value={handle}
          onChange={(e) => setHandle(cleanHandle(e.target.value))}
          placeholder="voce"
          autoCapitalize="off"
          autoCorrect="off"
          spellCheck={false}
        />
      </div>
      <label className="mt-4 block type-callout-emphasized text-secondary">{t.profile.name}</label>
      <input
        className="mt-1 w-full rounded-[10px] bg-quinary px-4 py-3 type-body outline-none"
        value={name}
        onChange={(e) => setName(e.target.value.slice(0, 50))}
      />
      <button
        className="mt-6 h-14 w-full rounded-pill bg-key type-[700_18px/24px] text-white hover:brightness-[1.08] disabled:opacity-60"
        disabled={busy || handle.length < 3}
        onClick={() => void onSave(handle, name)}
      >
        {t.profile.continue}
      </button>
    </div>
  );
}

function ProfileView({
  view,
  mine,
  signedIn,
  busy,
  copied,
  onEdit,
  onFind,
  onManage,
  onPeople,
  onFollow,
  onSignIn,
  onCopyLink,
  onSignOut,
  onOpenPlaylist,
}: {
  view: ProfileView;
  mine: boolean;
  signedIn: boolean;
  busy: boolean;
  copied: boolean;
  onEdit: () => void;
  onFind: () => void;
  onManage: () => void;
  onPeople: (which: 'followers' | 'following') => void;
  onFollow: () => void;
  onSignIn: () => void;
  onCopyLink: () => void;
  onSignOut: () => void;
  onOpenPlaylist: (id: string) => void;
}) {
  const t = useT();
  const shown = view.handle ?? '';
  const nowPlaying = view.now_playing;
  return (
    <div className="mx-auto mt-6 max-w-[680px]">
      {/* Banner, 16:9 like the stored picture; the photo overlaps its lower edge. */}
      <div className="relative aspect-video w-full overflow-visible rounded-[20px] bg-[linear-gradient(135deg,#2e1065,#6d28d9,#db2777)]">
        {view.banner && (
          <img src={view.banner} alt="" className="absolute inset-0 h-full w-full rounded-[20px] object-cover" referrerPolicy="no-referrer" />
        )}
        <div className="absolute -bottom-12 left-5 rounded-full border-4 border-(--pageBG)">
          <Avatar src={view.avatar} name={view.name || shown} size={112} />
        </div>
      </div>
      <div className="mt-16 px-1">
        <h2 className="type-title-1-emphasized">{view.name || `@${shown}`}</h2>
        {shown && <p className="type-body text-secondary">@{shown}</p>}
        {view.bio && <p className="mt-2 type-body">{view.bio}</p>}
        <div className="mt-3 flex gap-4 type-body">
          <button className="hover:underline" onClick={() => onPeople('followers')}>
            {t.profile.followersCount(view.followers)}
          </button>
          <button className="hover:underline" onClick={() => onPeople('following')}>
            {t.profile.followingCount(view.following)}
          </button>
        </div>
        {nowPlaying && (
          <div className="mt-4 flex items-center gap-3">
            {nowPlaying.artwork ? (
              <img src={nowPlaying.artwork} alt="" width={36} height={36} className="rounded-[6px] object-cover" referrerPolicy="no-referrer" />
            ) : (
              <span className="size-9 rounded-[6px] bg-quinary" aria-hidden="true" />
            )}
            <div className="min-w-0">
              <p className="type-callout-emphasized text-green">{t.profile.listeningNow}</p>
              <p className="truncate type-body">
                {nowPlaying.title} • {nowPlaying.artist}
              </p>
            </div>
          </div>
        )}
        <div className="mt-5 flex flex-wrap items-center gap-2">
          {mine ? (
            <>
              <button
                className="inline-flex h-9 items-center gap-2 rounded-pill border border-quaternary px-4 type-body-emphasized hover:bg-quinary"
                onClick={onEdit}
              >
                <Pencil size={15} />
                {t.profile.edit}
              </button>
              <button
                className="inline-flex h-9 items-center gap-2 rounded-pill border border-quaternary px-4 type-body-emphasized hover:bg-quinary"
                onClick={onFind}
              >
                <Search size={15} />
                {t.profile.find}
              </button>
              <button
                className="inline-flex h-9 items-center gap-2 rounded-pill border border-quaternary px-4 type-body-emphasized hover:bg-quinary"
                onClick={onManage}
              >
                <ListMusic size={15} />
                {t.profile.manage}
              </button>
            </>
          ) : signedIn ? (
            <button
              className="h-9 rounded-pill bg-key px-5 type-body-emphasized text-white hover:brightness-[1.08] disabled:opacity-60"
              disabled={busy}
              onClick={onFollow}
            >
              {view.following_them ? t.profile.following : t.profile.follow}
            </button>
          ) : (
            <button
              className="h-9 rounded-pill bg-key px-5 type-body-emphasized text-white hover:brightness-[1.08]"
              onClick={onSignIn}
            >
              {t.profile.signInToFollow}
            </button>
          )}
          <button
            className="inline-flex h-9 items-center gap-2 rounded-pill border border-quaternary px-4 type-body-emphasized hover:bg-quinary"
            onClick={onCopyLink}
            title={t.profile.copyLink}
          >
            <Share2 size={15} />
            {copied ? t.profile.linkCopied : t.profile.copyLink}
          </button>
          {mine && (
            <button className="ml-auto type-body text-red hover:underline" disabled={busy} onClick={onSignOut}>
              {t.profile.signOut}
            </button>
          )}
        </div>
        <h3 className="mt-8 type-title-2-emphasized">{t.profile.playlists}</h3>
        {view.playlists.length === 0 ? (
          <p className="mt-2 type-body text-secondary">
            {mine ? t.profile.noPlaylistsMine : t.profile.noPlaylists}
          </p>
        ) : (
          <ul className="mt-2">
            {view.playlists.map((p) => (
              <li key={p.id}>
                <button
                  type="button"
                  className="flex w-full items-center gap-3 rounded-[8px] py-2 text-left hover:bg-quinary"
                  onClick={() => onOpenPlaylist(p.id)}
                >
                  <PlaylistCover cover={p.cover} title={p.title} />
                  <div className="min-w-0">
                    <p className="truncate type-body-emphasized">{p.title}</p>
                    <p className="type-callout text-secondary">{t.profile.songs(p.count)}</p>
                  </div>
                </button>
              </li>
            ))}
          </ul>
        )}
      </div>
    </div>
  );
}

function EditProfile({
  view,
  busy,
  run,
  onDone,
}: {
  view: ProfileView;
  busy: boolean;
  run: (block: () => Promise<void>) => Promise<void>;
  onDone: (next: ProfileView) => void;
}) {
  const t = useT();
  const account = useProfile((s) => s.account);
  const [handle, setHandle] = useState(view.handle ?? '');
  const [name, setName] = useState(view.name);
  const [bio, setBio] = useState(view.bio);
  const [images, setImages] = useState({ avatar: view.avatar, banner: view.banner });
  const avatarInput = useRef<HTMLInputElement>(null);
  const bannerInput = useRef<HTMLInputElement>(null);

  async function pickImage(kind: 'avatar' | 'banner', file: File | undefined) {
    if (!file || !account) return;
    await run(async () => {
      const dataUrl = await fileToProfileImage(file, kind);
      const next = await setProfileImage(account.session, kind, dataUrl);
      setImages({ avatar: next.avatar, banner: next.banner });
    });
  }

  async function removeImage(kind: 'avatar' | 'banner') {
    if (!account) return;
    await run(async () => {
      const next = await setProfileImage(account.session, kind, '');
      setImages({ avatar: next.avatar, banner: next.banner });
    });
  }

  async function save() {
    if (!account) return;
    await run(async () => {
      const next = await updateProfile(account.session, { handle, name, bio });
      onDone({ ...next, avatar: images.avatar, banner: images.banner });
    });
  }

  return (
    <div className="mx-auto mt-6 max-w-[680px]">
      <div className="relative aspect-video w-full overflow-visible rounded-[20px] bg-[linear-gradient(135deg,#2e1065,#6d28d9,#db2777)]">
        {images.banner && (
          <img src={images.banner} alt="" className="absolute inset-0 h-full w-full rounded-[20px] object-cover" referrerPolicy="no-referrer" />
        )}
        <button
          className="absolute inset-0 grid place-items-center rounded-[20px] text-white/90 hover:bg-black/20"
          disabled={busy}
          onClick={() => bannerInput.current?.click()}
          aria-label={t.profile.changeBanner}
        >
          <Camera size={28} />
        </button>
        <div className="absolute -bottom-12 left-5">
          <button
            className="relative block rounded-full border-4 border-(--pageBG)"
            disabled={busy}
            onClick={() => avatarInput.current?.click()}
            aria-label={t.profile.changePhoto}
          >
            <Avatar src={images.avatar} name={name || handle} size={112} />
            <span className="absolute inset-0 grid place-items-center rounded-full text-white hover:bg-black/30">
              <Camera size={24} />
            </span>
          </button>
        </div>
      </div>
      <input
        ref={avatarInput}
        type="file"
        accept="image/*"
        className="hidden"
        onChange={(e) => {
          void pickImage('avatar', e.target.files?.[0]);
          e.target.value = '';
        }}
      />
      <input
        ref={bannerInput}
        type="file"
        accept="image/*"
        className="hidden"
        onChange={(e) => {
          void pickImage('banner', e.target.files?.[0]);
          e.target.value = '';
        }}
      />
      <div className="mt-16 px-1">
        <label className="block type-callout-emphasized text-secondary">{t.profile.name}</label>
        <input
          className="mt-1 w-full rounded-[10px] bg-quinary px-4 py-3 type-body outline-none"
          value={name}
          onChange={(e) => setName(e.target.value.slice(0, 50))}
          disabled={busy}
        />
        <label className="mt-4 block type-callout-emphasized text-secondary">{t.profile.handle}</label>
        <div className="mt-1 flex items-center rounded-[10px] bg-quinary px-4">
          <span className="type-body text-secondary">@</span>
          <input
            className="min-w-0 flex-1 bg-transparent py-3 type-body outline-none"
            value={handle}
            onChange={(e) => setHandle(cleanHandle(e.target.value))}
            disabled={busy}
            autoCapitalize="off"
            autoCorrect="off"
            spellCheck={false}
          />
        </div>
        <label className="mt-4 block type-callout-emphasized text-secondary">{t.profile.bio}</label>
        <textarea
          className="mt-1 w-full resize-none rounded-[10px] bg-quinary px-4 py-3 type-body outline-none"
          rows={2}
          value={bio}
          onChange={(e) => setBio(e.target.value.slice(0, 160))}
          disabled={busy}
        />
        <button
          className="mt-6 h-13 w-full rounded-pill bg-key py-3 type-[700_17px/22px] text-white hover:brightness-[1.08] disabled:opacity-60"
          disabled={busy || handle.length < 3}
          onClick={() => void save()}
        >
          {t.profile.save}
        </button>
        <div className="mt-2 flex flex-wrap gap-4">
          {images.avatar.includes('/api/profiles/img/') && (
            <button className="type-body text-key hover:underline" disabled={busy} onClick={() => void removeImage('avatar')}>
              {t.profile.removePhoto}
            </button>
          )}
          {images.banner && (
            <button className="type-body text-key hover:underline" disabled={busy} onClick={() => void removeImage('banner')}>
              {t.profile.removeBanner}
            </button>
          )}
        </div>
      </div>
    </div>
  );
}

function FindPeople({ onOpen }: { onOpen: (handle: string) => void }) {
  const t = useT();
  const session = useProfile((s) => s.account?.session ?? null);
  const [query, setQuery] = useState('');
  const [found, setFound] = useState<PersonSummary[]>([]);
  const [searching, setSearching] = useState(false);

  useEffect(() => {
    if (query.trim().length < 2) {
      setFound([]);
      setSearching(false);
      return;
    }
    setSearching(true);
    const timer = window.setTimeout(() => {
      searchPeople(query, session)
        .then(setFound)
        .catch(() => setFound([]))
        .finally(() => setSearching(false));
    }, 300);
    return () => window.clearTimeout(timer);
  }, [query, session]);

  return (
    <div className="mx-auto mt-6 max-w-[640px]">
      <h2 className="type-title-1-emphasized">{t.profile.findTitle}</h2>
      <div className="mt-4 flex items-center gap-2 rounded-[10px] bg-quinary px-4">
        <Search size={18} className="flex-none text-secondary" />
        <input
          className="min-w-0 flex-1 bg-transparent py-3 type-body outline-none"
          value={query}
          onChange={(e) => setQuery(e.target.value.slice(0, 30))}
          placeholder={t.profile.findPlaceholder}
          autoCapitalize="off"
          autoCorrect="off"
          spellCheck={false}
        />
      </div>
      {searching ? (
        <p className="mt-4 type-body text-secondary">{t.profile.searching}</p>
      ) : query.trim().length >= 2 && found.length === 0 ? (
        <p className="mt-4 type-body text-secondary">{t.profile.noResults}</p>
      ) : (
        <PeopleRows people={found} onOpen={onOpen} />
      )}
    </div>
  );
}

function PeopleList({
  handle,
  which,
  onOpen,
}: {
  handle: string;
  which: 'followers' | 'following';
  onOpen: (handle: string) => void;
}) {
  const t = useT();
  const session = useProfile((s) => s.account?.session ?? null);
  const [people, setPeople] = useState<PersonSummary[] | null>(null);

  useEffect(() => {
    let cancelled = false;
    getPeople(handle, which, session)
      .then((rows) => {
        if (!cancelled) setPeople(rows);
      })
      .catch(() => {
        if (!cancelled) setPeople([]);
      });
    return () => {
      cancelled = true;
    };
  }, [handle, which, session]);

  return (
    <div className="mx-auto mt-6 max-w-[640px]">
      <h2 className="type-title-1-emphasized">
        {which === 'followers' ? t.profile.followersTitle : t.profile.followingTitle}
      </h2>
      {people === null ? (
        <p className="mt-4 type-body text-secondary">{t.profile.loading}</p>
      ) : people.length === 0 ? (
        <p className="mt-4 type-body text-secondary">{t.profile.noOneHere}</p>
      ) : (
        <PeopleRows people={people} onOpen={onOpen} />
      )}
    </div>
  );
}

function PeopleRows({ people, onOpen }: { people: PersonSummary[]; onOpen: (handle: string) => void }) {
  return (
    <ul className="mt-2">
      {people.map((p) => (
        <li key={p.handle}>
          <button className="flex w-full items-center gap-3 rounded-[10px] px-1 py-2 text-start hover:bg-quinary" onClick={() => onOpen(p.handle)}>
            <Avatar src={p.avatar} name={p.name || p.handle} size={48} />
            <span className="min-w-0 flex-1">
              <span className="block truncate type-body-emphasized">{p.name || `@${p.handle}`}</span>
              <span className="block truncate type-callout text-secondary">@{p.handle}</span>
            </span>
            <ChevronRight size={18} className="flex-none text-secondary" />
          </button>
        </li>
      ))}
    </ul>
  );
}
