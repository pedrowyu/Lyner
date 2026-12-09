import { useEffect, useState } from 'react';
import { PageHeader } from '@/components/PageHeader';
import { useT } from '@/i18n';
import { driveSignInConfigured } from '@/data/backup/driveAuth';
import { useBackup, type RemoteDevice } from '@/data/backup/sync';
import { Toggle } from './IntegrationSettings';
import { settingsUi } from './settingsStyles';

/**
 * Settings › Backup (DriveBackupScreen on the phone): this browser's
 * listening in the listener's Google Drive, in the same place the Android
 * app keeps it — one device partition per browser, every other device's
 * listening pulled down into the Replay.
 */

function formatWhen(ts: number, never: string): string {
  if (!ts) return never;
  return new Date(ts).toLocaleString();
}

function DeviceRow({ device, mine, onRestore, onRemove }: {
  device: RemoteDevice;
  mine: boolean;
  onRestore: () => void;
  onRemove: () => void;
}) {
  const t = useT();
  const [confirm, setConfirm] = useState<'restore' | 'remove' | null>(null);
  return (
    <div className={settingsUi.integrationPlain}>
      <span className={settingsUi.integrationName}>
        <span className="block truncate">{device.name || device.deviceId}</span>
        <span className="block type-callout text-secondary">
          {t.backup.months(device.months)}
          {mine ? ` · ${t.backup.thisDevice}` : ''}
          {device.updatedAt ? ` · ${formatWhen(device.updatedAt, '')}` : ''}
        </span>
        {confirm === 'restore' && (
          <span className="mt-1 block type-callout text-secondary">
            {t.backup.restoreTitle}{' '}
            <button className="font-semibold text-key underline" onClick={() => { setConfirm(null); onRestore(); }}>
              {t.backup.restore}
            </button>{' '}
            <button className="underline" onClick={() => setConfirm(null)}>
              {t.backup.cancel}
            </button>
          </span>
        )}
        {confirm === 'remove' && (
          <span className="mt-1 block type-callout text-secondary">
            {t.backup.removeTitle}{' '}
            <button className="font-semibold text-key underline" onClick={() => { setConfirm(null); onRemove(); }}>
              {t.backup.remove}
            </button>{' '}
            <button className="underline" onClick={() => setConfirm(null)}>
              {t.backup.cancel}
            </button>
          </span>
        )}
      </span>
      <span className={settingsUi.value}>
        {!mine && (
          <button className={settingsUi.inlineButton} onClick={() => setConfirm('restore')}>
            {t.backup.restoreAs}
          </button>
        )}
        <button className={settingsUi.inlineButton} onClick={() => setConfirm('remove')}>
          {t.backup.remove}
        </button>
      </span>
    </div>
  );
}

export default function BackupPage() {
  const t = useT();
  const { settings, devices, progress, result, busy } = useBackup();
  const { connect, disconnect, syncNow, refreshDevices, restoreAs, remove, setAutoSync, renameDevice, clearResult } =
    useBackup.getState();
  const [name, setName] = useState(settings.identity.deviceName);

  useEffect(() => {
    setName(settings.identity.deviceName);
  }, [settings.identity.deviceName]);

  useEffect(() => {
    if (settings.account) void refreshDevices();
    // Once, on open: the list is what the page is for.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);

  const configured = driveSignInConfigured();
  const connected = settings.account !== null;

  return (
    <div className={settingsUi.centered}>
      <PageHeader title={t.backup.title} />
      <div className={settingsUi.body}>
        <p className={settingsUi.footer}>{t.backup.body}</p>

        {!configured && (
          <section className={settingsUi.group}>
            <div className={settingsUi.integrationPlain}>
              <span className={settingsUi.integrationName}>{t.backup.googleNotConfigured}</span>
            </div>
          </section>
        )}

        {configured && !connected && (
          <section className={settingsUi.group}>
            <div className={settingsUi.integrationPlain}>
              <span className={settingsUi.integrationName}>{t.backup.notConnected}</span>
              <button className={settingsUi.inlineButton} disabled={busy} onClick={() => void connect()}>
                {t.backup.connect}
              </button>
            </div>
          </section>
        )}

        {configured && connected && (
          <>
            <h2 className={settingsUi.sectionHeader}>{t.backup.title}</h2>
            <section className={settingsUi.group}>
              <div className={settingsUi.integrationPlain}>
                <span className={settingsUi.integrationName}>
                  {t.backup.connectedAs(settings.account?.email ?? '')}
                </span>
                <button className={settingsUi.inlineButton} disabled={busy} onClick={disconnect}>
                  {t.backup.disconnect}
                </button>
              </div>
              <label className={settingsUi.controlRow}>
                <span>{t.backup.device}</span>
                <input
                  className={settingsUi.input}
                  value={name}
                  aria-label={t.backup.rename}
                  onChange={(e) => setName(e.target.value)}
                  onBlur={() => renameDevice(name)}
                  onKeyDown={(e) => {
                    if (e.key === 'Enter') (e.target as HTMLInputElement).blur();
                  }}
                />
              </label>
              <Toggle
                label={t.backup.autoSync}
                detail={t.backup.autoSyncDetail}
                checked={settings.autoSync}
                onChange={setAutoSync}
              />
              <div className={settingsUi.integrationPlain}>
                <span className={settingsUi.integrationName}>
                  {t.backup.lastSync}: {formatWhen(settings.lastSyncAt, t.backup.never)}
                </span>
                <button className={settingsUi.inlineButton} disabled={busy} onClick={() => void syncNow()}>
                  {progress ? t.backup.syncing : t.backup.syncNow}
                </button>
              </div>
              {settings.needsSignIn && (
                <div className={settingsUi.integrationPlain}>
                  <span className={settingsUi.integrationName}>{t.backup.needsSignIn}</span>
                  <button className={settingsUi.inlineButton} disabled={busy} onClick={() => void connect()}>
                    {t.backup.signInAgain}
                  </button>
                </div>
              )}
              {settings.lastError && !settings.needsSignIn && (
                <div className={settingsUi.integrationPlain}>
                  <span className={settingsUi.integrationName}>
                    {t.backup.lastError}: {settings.lastError}
                  </span>
                </div>
              )}
              {result?.kind === 'synced' && (
                <div className={settingsUi.integrationPlain}>
                  <span className={settingsUi.integrationName}>
                    {t.backup.uploaded(result.uploaded)} · {t.backup.downloaded(result.downloaded)}
                  </span>
                  <button className={settingsUi.inlineButton} onClick={clearResult}>
                    {t.common.close}
                  </button>
                </div>
              )}
              {result?.kind === 'restored' && (
                <div className={settingsUi.integrationPlain}>
                  <span className={settingsUi.integrationName}>
                    {t.backup.restored(result.months, result.device)}
                  </span>
                  <button className={settingsUi.inlineButton} onClick={clearResult}>
                    {t.common.close}
                  </button>
                </div>
              )}
              {result?.kind === 'failed' && (
                <div className={settingsUi.integrationPlain}>
                  <span className={settingsUi.integrationName}>
                    {t.backup.syncFailed} {result.message}
                  </span>
                  <button className={settingsUi.inlineButton} onClick={clearResult}>
                    {t.common.close}
                  </button>
                </div>
              )}
            </section>

            <h2 className={settingsUi.sectionHeader}>{t.backup.devices}</h2>
            <section className={settingsUi.group}>
              {devices.kind === 'checking' && (
                <div className={settingsUi.integrationPlain}>
                  <span className={settingsUi.integrationName}>{t.backup.checking}</span>
                </div>
              )}
              {devices.kind === 'failed' && (
                <div className={settingsUi.integrationPlain}>
                  <span className={settingsUi.integrationName}>{devices.message}</span>
                  <button className={settingsUi.inlineButton} onClick={() => void refreshDevices()}>
                    {t.settings.retry}
                  </button>
                </div>
              )}
              {devices.kind === 'loaded' && devices.list.length === 0 && (
                <div className={settingsUi.integrationPlain}>
                  <span className={settingsUi.integrationName}>{t.backup.noDevices}</span>
                </div>
              )}
              {devices.kind === 'loaded' &&
                devices.list.map((device) => (
                  <DeviceRow
                    key={device.deviceId}
                    device={device}
                    mine={device.deviceId === settings.identity.deviceId}
                    onRestore={() => void restoreAs(device)}
                    onRemove={() => void remove(device)}
                  />
                ))}
            </section>
            <p className={settingsUi.footer}>{t.backup.devicesDetail}</p>
          </>
        )}

        <p className={settingsUi.footer}>{t.backup.settingsNote}</p>
      </div>
    </div>
  );
}
