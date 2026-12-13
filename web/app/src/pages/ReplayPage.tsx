import { useEffect, useMemo, useState } from 'react';
import { PageHeader } from '@/components/PageHeader';
import { PrefetchLink } from '@/components/PrefetchLink';
import { playTrack } from '@/components/music/play';
import type { Track } from '@/data/music/types';
import { summarizeBuckets, type ReplayPeriod, type ReplaySummary } from '@/data/backup/buckets';
import { allMonths, readAllOwnBuckets, readPeerBuckets, readPeers } from '@/data/backup/store';
import { useBackup } from '@/data/backup/sync';
import { useT } from '@/i18n';
import { settingsUi } from './settingsStyles';

/**
 * Replay: what this browser and every synced device have listened to, merged
 * the way the phone merges it — each device's months kept apart and added
 * only when read, so nothing is ever counted twice.
 */

const PERIODS: ReplayPeriod[] = ['week', 'month', 'year', 'all'];

function formatMs(ms: number, t: ReturnType<typeof useT>): string {
  if (ms < 3_600_000) return t.replay.minutes(Math.round(ms / 60_000));
  return t.replay.hours(Math.round((ms / 3_600_000) * 10) / 10);
}

function toTrack(song: ReplaySummary['songs'][number]): Track {
  return {
    videoId: song.id,
    title: song.title,
    artists: [{ name: song.artist, id: song.artistId }],
    album: song.album ? { name: song.album, id: song.albumId } : null,
    durationSec: null,
    explicit: false,
    thumbnail: song.art,
    index: null,
    plays: null,
  };
}

export default function ReplayPage() {
  const t = useT();
  const [period, setPeriod] = useState<ReplayPeriod>('month');
  const [tick, setTick] = useState(0);
  // A sync (or the recorder, while this page is open) changes what there is to read.
  const lastPullAt = useBackup((s) => s.settings.lastPullAt);
  const lastSyncAt = useBackup((s) => s.settings.lastSyncAt);

  useEffect(() => {
    const onFocus = (): void => setTick((n) => n + 1);
    window.addEventListener('focus', onFocus);
    const interval = window.setInterval(onFocus, 30_000);
    return () => {
      window.removeEventListener('focus', onFocus);
      window.clearInterval(interval);
    };
  }, []);

  const data = useMemo(() => {
    void tick;
    void lastPullAt;
    void lastSyncAt;
    const months = allMonths();
    const buckets = [
      ...readAllOwnBuckets(),
      ...months.flatMap((month) => readPeerBuckets(month)),
    ];
    const summary = summarizeBuckets(buckets, period);
    const peers = readPeers();
    const ownMonths = readAllOwnBuckets().length;
    const deviceNames = [
      ...(ownMonths > 0 ? [t.backup.thisDevice] : []),
      ...peers.filter((p) => Object.keys(p.months).length > 0).map((p) => p.name || p.deviceId),
    ];
    return { summary, deviceNames };
  }, [period, tick, lastPullAt, lastSyncAt, t]);

  const { summary } = data;
  const empty = summary.songs.length === 0;

  return (
    <div className={settingsUi.centered}>
      <PageHeader title={t.replay.title} />
      <div className={settingsUi.body}>
        <div className="mx-4 flex flex-wrap gap-2" role="tablist" aria-label={t.replay.title}>
          {PERIODS.map((p) => (
            <button
              key={p}
              role="tab"
              aria-selected={period === p}
              className={`${settingsUi.inlineButton} ${period === p ? 'bg-key text-white' : ''}`}
              onClick={() => setPeriod(p)}
            >
              {t.replay[p === 'all' ? 'allTime' : p]}
            </button>
          ))}
        </div>

        {empty ? (
          <>
            <p className={settingsUi.footer}>{t.replay.empty}</p>
            <p className={settingsUi.footer}>
              <PrefetchLink to="/settings/backup" className={settingsUi.inlineLink}>
                {t.replay.emptyDevices}
              </PrefetchLink>
            </p>
          </>
        ) : (
          <>
            <section className={settingsUi.group}>
              <div className={settingsUi.integrationPlain}>
                <span className={settingsUi.integrationName}>
                  {formatMs(summary.totalMs, t)} · {t.replay.plays(summary.totalPlays)}
                </span>
                <span className={settingsUi.value}>
                  {summary.distinctSongs} {t.replay.songs.toLowerCase()}
                </span>
              </div>
              <div className={settingsUi.integrationPlain}>
                <span className={settingsUi.integrationName}>
                  {summary.distinctArtists} {t.replay.artists.toLowerCase()} · {summary.distinctAlbums}{' '}
                  {t.replay.albums.toLowerCase()}
                </span>
                {summary.busiestDay && (
                  <span className={settingsUi.value}>
                    {t.replay.busiestDay}: {summary.busiestDay}
                  </span>
                )}
              </div>
              {summary.since && (
                <div className={settingsUi.integrationPlain}>
                  <span className={settingsUi.integrationName}>{t.replay.since(summary.since)}</span>
                  {data.deviceNames.length > 0 && (
                    <span className={settingsUi.value}>{t.replay.fromDevices(data.deviceNames.join(', '))}</span>
                  )}
                </div>
              )}
            </section>

            <h2 className={settingsUi.sectionHeader}>{t.replay.topSongs}</h2>
            <section className={settingsUi.group}>
              {summary.songs.slice(0, 25).map((song, i) => (
                <button
                  key={song.id}
                  className={`${settingsUi.integrationPlain} ${settingsUi.linkRow}`}
                  aria-label={t.replay.play(song.title)}
                  onClick={() => playTrack(toTrack(song))}
                >
                  <span className={settingsUi.integrationName}>
                    <span className="block truncate">
                      {i + 1}. {song.title}
                    </span>
                    <span className="block truncate type-callout text-secondary">{song.artist}</span>
                  </span>
                  <span className={settingsUi.value}>
                    {formatMs(song.ms, t)} · {t.replay.plays(song.plays)}
                  </span>
                </button>
              ))}
            </section>

            <h2 className={settingsUi.sectionHeader}>{t.replay.topArtists}</h2>
            <section className={settingsUi.group}>
              {summary.artists.slice(0, 15).map((artist) => (
                <div key={artist.title} className={settingsUi.integrationPlain}>
                  <span className={settingsUi.integrationName}>
                    <span className="block truncate">{artist.title}</span>
                    <span className="block truncate type-callout text-secondary">
                      {t.replay.plays(artist.plays)}
                    </span>
                  </span>
                  <span className={settingsUi.value}>{formatMs(artist.ms, t)}</span>
                </div>
              ))}
            </section>

            <h2 className={settingsUi.sectionHeader}>{t.replay.topAlbums}</h2>
            <section className={settingsUi.group}>
              {summary.albums.slice(0, 15).map((album) => (
                <div key={`${album.title} ${album.subtitle ?? ''}`} className={settingsUi.integrationPlain}>
                  <span className={settingsUi.integrationName}>
                    <span className="block truncate">{album.title}</span>
                    <span className="block truncate type-callout text-secondary">{album.subtitle}</span>
                  </span>
                  <span className={settingsUi.value}>{formatMs(album.ms, t)}</span>
                </div>
              ))}
            </section>
          </>
        )}
      </div>
    </div>
  );
}
