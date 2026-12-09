import type { DiscordPresenceOptions } from '@lyner/shared/bridge';
import { useAppleAccess } from '@/data/apple/artistArt';
import { useAppleSettings } from '@/data/apple/motionArt';
import { useHostAccess } from '@/extension/useHostAccess';
import { LYRIC_EXTENSION_ORIGINS } from '@/lyrics/http';
import { useSpotifySettings } from '@/data/spotify/canvas';
import {
  useDiscord,
  useDiscordConnect,
  useDiscordDisconnect,
  useDiscordEnabled,
  useDiscordOptions,
  type DiscordStatus,
} from '@/extension/useDiscord';
import {
  openSpotifySignIn,
  useRefreshSpotifyAuth,
  useSetSpotifyConnected,
  useSpotifyAuth,
  type SpotifyAuthStatus,
} from '@/extension/useSpotifyAuth';
import { useT, type LocaleDict } from '@/i18n';
import { settingsUi } from './settingsStyles';
import { Select } from '@/components/Select';

/** Allowed, or an Allow button that opens the extension's permission page. */
function HostAccessValue({ access, request }: ReturnType<typeof useHostAccess>) {
  const t = useT();
  const text = {
    checking: t.settings.checking,
    unavailable: t.settings.needsExtension,
    granted: t.settings.allowed,
    needed: t.settings.notAllowed,
  }[access];
  return (
    <span className={settingsUi.value}>
      <span>{text}</span>
      {access === 'needed' && (
        <button className={settingsUi.inlineButton} onClick={request}>
          {t.settings.allow}
        </button>
      )}
    </span>
  );
}

/** The Apple Music section's access row: one grant covers artist art and animated artwork. */
export function AppleMusicIntegration() {
  return <HostAccessValue {...useAppleAccess()} />;
}

/** The Apple Music section's switches. Neither needs an Apple Music account. */
export function AppleMusicToggles() {
  const t = useT();
  const { artistArt, motion, setArtistArt, setMotion } = useAppleSettings();
  return (
    <>
      <Toggle
        label={t.settings.artistArt}
        detail={t.settings.artistArtDetail}
        checked={artistArt}
        onChange={setArtistArt}
      />
      <Toggle
        label={t.settings.animatedArtwork}
        detail={t.settings.animatedArtworkDetail}
        checked={motion}
        onChange={setMotion}
      />
    </>
  );
}

/**
 * The lyric sources a page can't ask itself (KuGou, Genius…), as in the Lyrics
 * dialog.
 */
export function LyricSourcesAccess() {
  return <HostAccessValue {...useHostAccess(LYRIC_EXTENSION_ORIGINS)} />;
}

/** The Spotify row's words and button (SpotifyLibraryScreen's states). */
export function SpotifyIntegration() {
  const t = useT();
  const auth = useSpotifyAuth();
  const connect = useSetSpotifyConnected();
  const retry = useRefreshSpotifyAuth();
  if (auth.state !== 'ready') return <span className={settingsUi.value}>{spotifyText(auth, t)}</span>;
  const { browserSignedIn, connected, signedIn } = auth.auth;
  const action = !browserSignedIn
    ? { label: t.settings.signIn, run: openSpotifySignIn }
    : !connected
      ? { label: t.settings.connect, run: () => connect.mutate(true) }
      : !signedIn
        ? { label: t.settings.retry, run: () => retry.mutate() }
        : { label: t.settings.disconnect, run: () => connect.mutate(false) };
  return (
    <span className={settingsUi.value}>
      <span title={auth.auth.problem ?? undefined}>{spotifyText(auth, t)}</span>
      <button className={settingsUi.inlineButton} onClick={action.run} disabled={connect.isPending || retry.isPending}>
        {action.label}
      </button>
    </span>
  );
}

function spotifyText(auth: SpotifyAuthStatus, t: LocaleDict): string {
  if (auth.state === 'checking') return t.settings.checking;
  if (auth.state === 'unavailable') return t.settings.notAvailableYet;
  const { browserSignedIn, connected, signedIn, user } = auth.auth;
  if (!browserSignedIn) return t.settings.notSignedInBrowser;
  if (!connected) return t.settings.disconnected;
  return signedIn ? t.settings.signedInAs(user?.name ?? t.settings.yourAccount) : t.settings.couldntReadAccount;
}

export function DiscordIntegration() {
  const t = useT();
  const status = useDiscord();
  const connect = useDiscordConnect();
  const disconnect = useDiscordDisconnect();
  const text = discordText(status, t);
  if (status.state !== 'ready' || !status.discord.available) return <span className={settingsUi.value}>{text}</span>;
  const connected = status.discord.connected;
  return (
    <span className={settingsUi.value}>
      <span title={status.discord.problem ?? undefined}>{text}</span>
      <button
        className={settingsUi.inlineButton}
        onClick={() => (connected ? disconnect.mutate() : connect.mutate())}
        disabled={connect.isPending || disconnect.isPending}
      >
        {connected ? t.settings.disconnect : t.settings.connect}
      </button>
    </span>
  );
}

function discordText(status: DiscordStatus, t: LocaleDict): string {
  if (status.state === 'checking') return t.settings.checking;
  if (status.state === 'unavailable') return t.settings.notInBuild;
  const { available, connected, enabled, user, gateway, problem } = status.discord;
  if (!available) return t.settings.notInBuild;
  if (!connected || !user) return t.settings.notConnected;
  if (!enabled) return t.settings.presenceOff(user.name);
  if (gateway === 'error') return problem ?? t.settings.couldntConnect;
  if (gateway === 'ready') return t.settings.showingWhatYouPlay(user.name);
  if (gateway === 'connecting') return t.settings.connecting(user.name);
  return t.settings.on(user.name);
}

export function Toggle({ label, detail, checked, onChange }: { label: string; detail?: string; checked: boolean; onChange: (on: boolean) => void }) {
  return (
    <label className={settingsUi.controlRow}>
      <span className={settingsUi.rowText}>
        <span>{label}</span>
        {detail && <span className={settingsUi.rowDetail}>{detail}</span>}
      </span>
      <input type="checkbox" className={settingsUi.switch} checked={checked} onChange={(e) => onChange(e.currentTarget.checked)} />
    </label>
  );
}

/** Spotify Canvas behind the lyrics; only offered once signed in to Spotify. */
export function CanvasToggle() {
  const t = useT();
  const auth = useSpotifyAuth();
  const canvas = useSpotifySettings((s) => s.canvas);
  const setCanvas = useSpotifySettings((s) => s.setCanvas);
  if (auth.state !== 'ready' || !auth.auth.signedIn) return null;
  return (
    <Toggle
      label={t.settings.spotifyCanvas}
      detail={t.settings.spotifyCanvasDetail}
      checked={canvas}
      onChange={setCanvas}
    />
  );
}

/** Discord presence (prompt §7.3): opt-in, with the one-line warning, then how the card reads. */
export function DiscordSettings() {
  const t = useT();
  const status = useDiscord();
  const setEnabled = useDiscordEnabled();
  const options = useDiscordOptions((s) => s.options);
  const set = useDiscordOptions((s) => s.set);
  if (status.state !== 'ready' || !status.discord.available || !status.discord.connected) return null;
  const on = status.discord.enabled;
  const activityTypes: { value: DiscordPresenceOptions['activityType']; label: string }[] = [
    { value: 'listening', label: t.settings.listeningTo },
    { value: 'playing', label: t.settings.playing },
    { value: 'watching', label: t.settings.watching },
    { value: 'competing', label: t.settings.competingIn },
  ];
  const statuses: { value: DiscordPresenceOptions['status']; label: string }[] = [
    { value: 'online', label: t.settings.online },
    { value: 'idle', label: t.settings.idle },
    { value: 'dnd', label: t.settings.dnd },
    { value: 'invisible', label: t.settings.invisible },
  ];
  return (
    <>
      <section className={settingsUi.group}>
        <Toggle label={t.settings.showWhatYouPlay} checked={on} onChange={(v) => setEnabled.mutate(v)} />
        {on && (
          <>
            <label className={settingsUi.controlRow}>
              <span>{t.settings.activity}</span>
              <Select
                label={t.settings.activity}
                value={options.activityType}
                options={activityTypes}
                onChange={(activityType) => set({ activityType })}
              />
            </label>
            <label className={settingsUi.controlRow}>
              <span>{t.settings.name}</span>
              <input
                className={settingsUi.input}
                placeholder="Lyner"
                value={options.activityName}
                onChange={(e) => set({ activityName: e.currentTarget.value })}
              />
            </label>
            <label className={settingsUi.controlRow}>
              <span>{t.settings.status}</span>
              <Select label={t.settings.status} value={options.status} options={statuses} onChange={(status) => set({ status })} />
            </label>
            <Toggle
              label={t.settings.leadWithSong}
              detail={t.settings.leadWithSongDetail}
              checked={options.useDetails}
              onChange={(v) => set({ useDetails: v })}
            />
            <Toggle label={t.settings.listenButton} checked={options.button1Visible} onChange={(v) => set({ button1Visible: v })} />
            {options.button1Visible && (
              <label className={settingsUi.controlRow}>
                <span>{t.settings.listenButtonText}</span>
                <input
                  className={settingsUi.input}
                  placeholder={t.settings.listenButtonPlaceholder}
                  value={options.button1Text}
                  onChange={(e) => set({ button1Text: e.currentTarget.value })}
                />
              </label>
            )}
            <Toggle label={t.settings.lynerButton} checked={options.button2Visible} onChange={(v) => set({ button2Visible: v })} />
            {options.button2Visible && (
              <label className={settingsUi.controlRow}>
                <span>{t.settings.lynerButtonText}</span>
                <input
                  className={settingsUi.input}
                  placeholder={t.settings.lynerButtonPlaceholder}
                  value={options.button2Text}
                  onChange={(e) => set({ button2Text: e.currentTarget.value })}
                />
              </label>
            )}
          </>
        )}
      </section>
      <p className={settingsUi.footer}>{t.settings.tokenWarning}</p>
    </>
  );
}
