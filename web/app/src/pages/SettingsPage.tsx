import { ChevronRight, HardDrive, Users } from 'lucide-react';
import { lazy, Suspense, useState, type ComponentType, type ReactNode } from 'react';
import { MdOutlineExtension } from 'react-icons/md';
import { SiApplemusic, SiDiscord, SiSpotify, SiYoutubemusic } from 'react-icons/si';
import { PageHeader } from '@/components/PageHeader';
import { PrefetchLink } from '@/components/PrefetchLink';
import { useDiscord } from '@/extension/useDiscord';
import { useExtension } from '@/extension/useExtension';
import { useYtAuth } from '@/extension/useYtAuth';
import { useBackup } from '@/data/backup/sync';
import { SUPPORTED_LOCALES, useLocale, useT, type LocaleCode, type LocaleDict } from '@/i18n';
import { useParty } from '@/party/useParty';
import { useHistorySettings } from '@/playback/historyReporting';
import { Select } from '@/components/Select';
import { AUTOMIX_BARS } from '@/playback/automix/choices';
import { CROSSFADE_CHOICES, usePlayer } from '@/state/player';
import { AppleMusicIntegration, AppleMusicToggles, CanvasToggle, DiscordIntegration, LyricSourcesAccess, SpotifyIntegration, Toggle } from './IntegrationSettings';
import { settingsUi } from './settingsStyles';

const LyricsSettings = lazy(() => import('@/shell/LyricsSettings').then((m) => ({ default: m.LyricsSettings })));

/** An integration's coloured glyph, as on the Extension page. */
function Glyph({ Icon, color, ink }: { Icon: ComponentType<{ size?: number }>; color: string; ink?: string }) {
  return (
    <span className={settingsUi.integrationIcon} style={{ backgroundColor: color, ...(ink && { color: ink }) }}>
      <Icon size={15} />
    </span>
  );
}

/** A row that opens a page of its own. */
function LinkRow({ to, icon, title, value }: { to: string; icon?: ReactNode; title: string; value?: string | null }) {
  return (
    <PrefetchLink to={to} className={`${icon ? settingsUi.integration : settingsUi.integrationPlain} ${settingsUi.linkRow}`}>
      {icon}
      <span className={settingsUi.integrationName}>{title}</span>
      <span className={settingsUi.value}>
        {value}
        <ChevronRight size={16} />
      </span>
    </PrefetchLink>
  );
}

function youtubeText(auth: ReturnType<typeof useYtAuth>, t: LocaleDict): string {
  if (auth.state === 'checking') return t.settings.checking;
  if (auth.state === 'unavailable') return t.settings.needsExtension;
  const { browserSignedIn, connected, active } = auth.auth;
  if (!browserSignedIn) return t.settings.notSignedIn;
  if (!connected) return t.settings.disconnected;
  return active ? active.name : t.settings.signedIn;
}

/**
 * Settings (SettingsSheet on the phone): the account and its integrations,
 * Listen Together, playback and lyrics, in the same grouped rows.
 */
export default function SettingsPage() {
  const t = useT();
  const { locale, setLocale } = useLocale();
  const extension = useExtension();
  const yt = useYtAuth();
  const discord = useDiscord();
  const party = useParty();
  const autoplay = usePlayer((s) => s.autoplay);
  const crossfadeSec = usePlayer((s) => s.crossfadeSec);
  const automix = usePlayer((s) => s.automix);
  const automixBars = usePlayer((s) => s.automixBars);
  const showNerdStats = usePlayer((s) => s.showNerdStats);
  const shareHistory = useHistorySettings((s) => s.share);
  const setShareHistory = useHistorySettings((s) => s.setShare);
  const backupAccount = useBackup((s) => s.settings.account);
  const { setAutoplay, setCrossfade, setAutomix, setAutomixBars, setShowNerdStats } = usePlayer.getState();
  const [lyrics, setLyrics] = useState(false);
  const present = extension.state === 'present';
  const discordText =
    discord.state === 'ready' && discord.discord.connected
      ? discord.discord.enabled
        ? t.common.on
        : t.common.off
      : discord.state === 'ready' && discord.discord.available
        ? t.settings.notConnected
        : null;

  return (
    <div className={settingsUi.centered}>
      <PageHeader title={t.settings.title} />
      <div className={settingsUi.body}>
        <h2 className={settingsUi.sectionHeader}>{t.settings.language}</h2>
        <section className={settingsUi.group}>
          <label className={settingsUi.controlRow}>
            <span>{t.settings.language}</span>
            <Select<LocaleCode>
              label={t.settings.language}
              value={locale}
              options={SUPPORTED_LOCALES.map((l) => ({ value: l.code, label: l.label }))}
              onChange={setLocale}
            />
          </label>
        </section>
        <p className={settingsUi.footer}>{t.settings.languageDetail}</p>

        <h2 className={settingsUi.sectionHeader}>{t.settings.accountIntegrations}</h2>
        <section className={settingsUi.group}>
          <div className={settingsUi.integration}>
            <Glyph Icon={SiYoutubemusic} color="#ffffff" ink="#ff0033" />
            <span className={settingsUi.integrationName}>{t.settings.youtubeMusic}</span>
            <span className={settingsUi.value}>{youtubeText(yt, t)}</span>
          </div>
          <div className={settingsUi.integration}>
            <Glyph Icon={SiSpotify} color="#1ed760" />
            <span className={settingsUi.integrationName}>{t.settings.spotify}</span>
            {present ? <SpotifyIntegration /> : <span className={settingsUi.value}>{t.settings.needsExtension}</span>}
          </div>
          {present && discord.state === 'ready' && discord.discord.available && (
            <LinkRow to="/settings/discord" icon={<Glyph Icon={SiDiscord} color="#5865f2" />} title={t.settings.discord} value={discordText} />
          )}
          <LinkRow
            to="/extension"
            icon={<Glyph Icon={MdOutlineExtension} color="#636366" />}
            title={t.settings.lynerExtension}
            value={present ? t.settings.version(extension.extension.info.version) : t.settings.notInstalled}
          />
        </section>
        <section className={`${settingsUi.group} mt-3 empty:hidden`}>
          <Toggle
            label={t.settings.shareHistory}
            detail={
              present && !extension.extension.info.capabilities.includes('yt.stats')
                ? t.settings.shareHistoryUpdate
                : t.settings.shareHistoryDetail
            }
            checked={shareHistory}
            onChange={setShareHistory}
          />
          <CanvasToggle />
        </section>

        <h2 className={settingsUi.sectionHeader}>{t.settings.appleMusic}</h2>
        <section className={settingsUi.group}>
          <div className={settingsUi.integration}>
            <Glyph Icon={SiApplemusic} color="#fa2d48" />
            <span className={settingsUi.integrationName}>{t.settings.extensionAccess}</span>
            {present ? <AppleMusicIntegration /> : <span className={settingsUi.value}>{t.settings.needsExtension}</span>}
          </div>
          <AppleMusicToggles />
        </section>
        <p className={settingsUi.footer}>{t.settings.appleMusicDetail}</p>

        <h2 className={settingsUi.sectionHeader}>{t.backup.title}</h2>
        <section className={settingsUi.group}>
          <LinkRow
            to="/settings/backup"
            icon={<Glyph Icon={HardDrive} color="#6d28d9" />}
            title={t.backup.title}
            value={backupAccount ? backupAccount.email : t.backup.notConnected}
          />
        </section>

        <h2 className={settingsUi.sectionHeader}>{t.settings.listenTogether}</h2>
        <section className={settingsUi.group}>
          <LinkRow
            to="/settings/listen-together"
            icon={<Glyph Icon={Users} color="#fa2d48" />}
            title={t.settings.listenTogether}
            value={party.code ? t.settings.inParty(party.code) : t.settings.listenInSync}
          />
        </section>

        <h2 className={settingsUi.sectionHeader}>{t.settings.playback}</h2>
        <section className={settingsUi.group}>
          <Toggle
            label={t.settings.autoplay}
            detail={t.settings.autoplayDetail}
            checked={autoplay}
            onChange={setAutoplay}
          />
          <label className={settingsUi.controlRow}>
            <span>{t.settings.crossfade}</span>
            <Select<number | 'automix'>
              label={t.settings.crossfade}
              value={automix ? 'automix' : crossfadeSec}
              options={[
                ...CROSSFADE_CHOICES.map((seconds) => ({ value: seconds, label: seconds === 0 ? t.settings.off : t.settings.seconds(seconds) })),
                { value: 'automix', label: t.settings.automix },
              ]}
              onChange={(value) => (value === 'automix' ? setAutomix(true) : setCrossfade(value))}
            />
          </label>
          {automix && (
            <label className={settingsUi.controlRow}>
              <span>{t.settings.blendLength}</span>
              <Select
                label={t.settings.blendLength}
                value={automixBars}
                options={AUTOMIX_BARS.map((bars) => ({ value: bars, label: t.settings.upToBars(bars) }))}
                onChange={setAutomixBars}
              />
            </label>
          )}
          <Toggle
            label={t.settings.showNerdStats}
            detail={t.settings.showNerdStatsDetail}
            checked={showNerdStats}
            onChange={setShowNerdStats}
          />
        </section>
        {automix && (
          <p className={settingsUi.footer}>{t.settings.automixDetail}</p>
        )}

        <h2 className={settingsUi.sectionHeader}>{t.settings.lyrics}</h2>
        <section className={settingsUi.group}>
          <button className={`${settingsUi.integrationPlain} ${settingsUi.linkRow}`} onClick={() => setLyrics(true)}>
            <span className={settingsUi.integrationName}>{t.settings.lyricSources}</span>
            <span className={settingsUi.value}>
              {t.settings.lyricSourcesDetail}
              <ChevronRight size={16} />
            </span>
          </button>
          <div className={settingsUi.integrationPlain}>
            <span className={settingsUi.integrationName}>{t.settings.lyricSourcesAccess}</span>
            {present ? <LyricSourcesAccess /> : <span className={settingsUi.value}>{t.settings.needsExtension}</span>}
          </div>
        </section>
      </div>
      {lyrics && (
        <Suspense fallback={null}>
          <LyricsSettings onClose={() => setLyrics(false)} />
        </Suspense>
      )}
    </div>
  );
}
