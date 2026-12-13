/**
 * Keeps this account's devices' listening in step through Google Drive,
 * mirroring the phone's `ReplaySync` + `DriveBackup`.
 *
 * Each device writes only its own partition — `replay-<deviceId>-<month>`
 * plus `device-<deviceId>` — and downloads everybody else's, which the
 * Replay adds in when it is read. Because nothing is ever folded into
 * anyone else's partition, every play is in exactly one place, and a sync
 * can run any number of times in any order without changing the totals.
 *
 * Two differences from the phone, both deliberate:
 *
 * - The phone only sees files of its own build channel (DEV files carry
 *   `channel: dev`, the released app's carry none). The web reads devices
 *   of *any* channel, so the phone's history shows here whichever build
 *   it runs. The web writes its own files with no channel property — the
 *   released app's convention — so a DEV phone does not pull the web's
 *   months back; the phone's history still comes here.
 * - The manifest's `settings` are empty: the web's settings live in the
 *   browser and have no Android equivalent to restore. Restoring as the
 *   web device on the phone therefore carries no settings, as restoring
 *   as a fresh install would.
 */

import { create } from 'zustand';
import {
  canonicalBytes,
  decodeBucket,
  decodeManifest,
  gunzip,
  gzip,
  isEmptyBucket,
  minusBuckets,
  plusBuckets,
  sha256Hex,
  type DeviceManifest,
  type StoredBucket,
} from './buckets';
import {
  deleteDriveFile,
  downloadDriveFile,
  driveProfile,
  listDriveFiles,
  putDriveFile,
  DriveUnauthorized,
  type DriveFile,
} from './drive';
import {
  requestDriveTokenInteractive,
  requestDriveTokenSilent,
  revokeDriveToken,
} from './driveAuth';
import {
  allMonths,
  clearSyncedHashes,
  hasSynced,
  loadSettings,
  newInstallId,
  readAllOwnBuckets,
  readOwnBucket,
  readPeerBucket,
  readPeers,
  readSyncedBucket,
  readSyncedHash,
  removeOwnBucket,
  removePeer,
  removePeerBucket,
  saveSettings,
  writeOwnBucket,
  writePeerBucket,
  writePeers,
  writeSyncedBucket,
  writeSyncedHash,
  type BackupIdentity,
  type BackupSettings,
  type PeerInfo,
} from './store';

/** A device found in Drive, for the device list and the chooser. */
export interface RemoteDevice {
  deviceId: string;
  name: string;
  updatedAt: number;
  months: number;
  sizeBytes: number;
  manifest: DeviceManifest;
}

export type SyncStep =
  | { kind: 'preparing' }
  | { kind: 'uploading'; done: number; total: number }
  | { kind: 'downloading'; device: string; done: number; total: number }
  | { kind: 'restoring' };

export interface SyncReport {
  identity: BackupIdentity;
  uploaded: number;
  downloaded: number;
  devices: RemoteDevice[];
  /** Set when another install restored as this device: the name this one forked to. */
  forkedTo: string | null;
}

export type DevicesState =
  | { kind: 'unknown' }
  | { kind: 'checking' }
  | { kind: 'loaded'; list: RemoteDevice[] }
  | { kind: 'failed'; message: string };

export type SyncResult =
  | { kind: 'synced'; uploaded: number; downloaded: number }
  | { kind: 'restored'; months: number; device: string }
  | { kind: 'failed'; message: string; restoring: boolean };

interface BackupState {
  settings: BackupSettings;
  devices: DevicesState;
  progress: SyncStep | null;
  result: SyncResult | null;
  /** A sync (or restore) is running; the page disables its buttons. */
  busy: boolean;
  setAutoSync: (on: boolean) => void;
  renameDevice: (name: string) => void;
  clearResult: () => void;
  connect: () => Promise<void>;
  disconnect: () => void;
  refreshDevices: () => Promise<void>;
  syncNow: () => Promise<void>;
  restoreAs: (device: RemoteDevice) => Promise<void>;
  remove: (device: RemoteDevice) => Promise<void>;
}

const KIND = 'kind';
const KIND_DEVICE = 'device';
const KIND_REPLAY = 'replay';
const DEVICE_ID = 'deviceId';
const MONTH = 'month';

function props(pairs: Record<string, string>): Record<string, string> {
  return pairs;
}

interface Listing {
  manifests: Map<string, DriveFile>;
  /** Device → month → file. */
  months: Map<string, Map<string, DriveFile>>;
}

function buildListing(files: DriveFile[]): Listing {
  const manifests = new Map<string, DriveFile>();
  const months = new Map<string, Map<string, DriveFile>>();
  for (const file of files) {
    // No channel filter: the web reads the DEV and the released app's devices alike.
    if (file.properties[KIND] === KIND_DEVICE && file.properties[DEVICE_ID]) {
      manifests.set(file.properties[DEVICE_ID], file);
    } else if (file.properties[KIND] === KIND_REPLAY && file.properties[DEVICE_ID] && file.properties[MONTH]) {
      const deviceId = file.properties[DEVICE_ID];
      const month = file.properties[MONTH];
      let byMonth = months.get(deviceId);
      if (!byMonth) {
        byMonth = new Map();
        months.set(deviceId, byMonth);
      }
      byMonth.set(month, file);
    }
  }
  return { manifests, months };
}

async function readManifest(token: string, file: DriveFile): Promise<DeviceManifest> {
  const bytes = await gunzip(await downloadDriveFile(token, file.id));
  const manifest = decodeManifest(new TextDecoder().decode(bytes));
  if (!manifest) throw new Error('That device’s record could not be read');
  return manifest;
}

function devicesOf(token: string, listing: Listing): Promise<RemoteDevice[]> {
  return Promise.all(
    [...listing.manifests.entries()].map(async ([id, file]) => {
      const manifest = await readManifest(token, file).catch(() => null);
      if (!manifest) return null;
      const files = listing.months.get(id) ?? new Map();
      return {
        deviceId: id,
        name: manifest.name,
        updatedAt: manifest.updatedAt,
        months: Object.keys(manifest.months).filter((m) => files.has(m)).length,
        sizeBytes: [...files.values()].reduce((sum, f) => sum + f.sizeBytes, 0) + file.sizeBytes,
        manifest,
      } satisfies RemoteDevice;
    }),
  ).then((devices) =>
    devices
      .filter((d): d is RemoteDevice => d !== null)
      .sort((a, b) => b.updatedAt - a.updatedAt),
  );
}

/** Every device in Drive, this one included, newest sync first. */
export async function listDevices(token: string): Promise<RemoteDevice[]> {
  const listing = buildListing(await listDriveFiles(token));
  return devicesOf(token, listing);
}

// ---- Planners (pure, tested) -------------------------------------------------

/**
 * This device's months to upload — changed since last uploaded, or missing
 * from Drive — and to delete, pruned here but still in Drive.
 */
export function planPush(
  local: Record<string, string>,
  synced: Record<string, string | null>,
  remote: Set<string>,
): { upload: string[]; delete: string[] } {
  return {
    upload: Object.keys(local)
      .filter((month) => synced[month] !== local[month] || !remote.has(month))
      .sort(),
    delete: [...remote].filter((month) => !(month in local)).sort(),
  };
}

/**
 * One other device's months to fetch — listed in its manifest, present in
 * Drive, and changed since the copy held — and to drop, held here but no
 * longer listed.
 */
export function planPull(
  listed: Set<string>,
  remoteMd5: Record<string, string | null>,
  held: Record<string, string>,
): { download: string[]; drop: string[] } {
  const available = [...listed].filter((month) => month in remoteMd5);
  return {
    download: available.filter((month) => held[month] == null || held[month] !== remoteMd5[month]).sort(),
    drop: Object.keys(held)
      .filter((month) => !available.includes(month))
      .sort(),
  };
}

/** Whether another install has restored as this device since this one took it. */
export function supersededBy(
  identity: BackupIdentity,
  manifest: DeviceManifest | null,
  manifestAt: string | null,
): boolean {
  return (
    manifest !== null &&
    manifest.ownerInstall !== '' &&
    manifest.ownerInstall !== identity.installId &&
    manifestAt !== identity.adoptedManifestAt
  );
}

// ---- Sync ---------------------------------------------------------------------

async function withToken<T>(block: (token: string) => Promise<T>): Promise<T> {
  const first = await requestDriveTokenSilent();
  try {
    return await block(first);
  } catch (e) {
    if (e instanceof DriveUnauthorized) {
      const second = await requestDriveTokenSilent();
      return block(second);
    }
    throw e;
  }
}

function deviceNameFallback(): string {
  return 'Web';
}

/**
 * One sync. With [push], this device's changed months and its manifest go
 * up first; then every other device's changed months come down.
 */
export async function syncBackup(
  token: string,
  identity: BackupIdentity,
  push: boolean,
  onStep: (step: SyncStep) => void,
): Promise<SyncReport> {
  onStep({ kind: 'preparing' });
  let me = identity;
  const deviceId = me.deviceId;
  if (!deviceId) throw new Error('Choose this browser’s device first');
  let listing = buildListing(await listDriveFiles(token));
  let forkedTo: string | null = null;

  // Another install has restored as this device since this one last synced.
  // Whatever was listened to here since that last sync is this browser's
  // alone, so it carries on as a device of its own with exactly that.
  const ownManifestFile = listing.manifests.get(deviceId);
  const ownManifest = ownManifestFile
    ? await readManifest(token, ownManifestFile).catch(() => null)
    : null;
  if (supersededBy(me, ownManifest, ownManifestFile?.modifiedAt ?? null)) {
    const unsynced = readAllOwnBuckets().flatMap((month) => {
      const before = readSyncedBucket(month.month);
      const left = before ? minusBuckets(month, before) : month;
      return isEmptyBucket(left) ? [] : [left];
    });
    for (const month of allMonths()) removeOwnBucket(month);
    for (const bucket of unsynced) writeOwnBucket(bucket);
    clearSyncedHashes();
    const name = `${me.deviceName || deviceNameFallback()} (2)`;
    me = { ...me, deviceId: newInstallId(), deviceName: name, adoptedManifestAt: null };
    forkedTo = name;
  }
  const myId = me.deviceId as string;

  let uploaded = 0;
  if (push) {
    const own = readAllOwnBuckets();
    const canonical = new Map(own.map((bucket) => [bucket.month, canonicalBytes(bucket)]));
    const hashes = new Map(
      [...canonical.entries()].map(([month, bytes]) => [month, sha256Hex(bytes)] as const),
    );
    const hashValues: Record<string, string> = {};
    for (const [month, promise] of hashes) hashValues[month] = await promise;
    const remoteOwn = listing.months.get(myId) ?? new Map<string, DriveFile>();
    const synced: Record<string, string | null> = {};
    for (const month of canonical.keys()) synced[month] = readSyncedHash(month);
    const plan = planPush(hashValues, synced, new Set(remoteOwn.keys()));
    for (let i = 0; i < plan.upload.length; i++) {
      const month = plan.upload[i] as string;
      onStep({ kind: 'uploading', done: i, total: plan.upload.length });
      const bytes = canonical.get(month) as Uint8Array;
      await putDriveFile(
        token,
        `replay-${myId}-${month}.json.gz`,
        await gzip(bytes),
        props({ [KIND]: KIND_REPLAY, [DEVICE_ID]: myId, [MONTH]: month }),
        remoteOwn.get(month)?.id ?? null,
      );
      writeSyncedHash(month, hashValues[month] as string);
      writeSyncedBucket(month, new TextDecoder().decode(bytes));
      uploaded++;
    }
    for (const month of plan.delete) {
      const file = remoteOwn.get(month);
      if (file) await deleteDriveFile(token, file.id);
      removeOwnBucket(month);
    }
    // Last, so a peer never reads a month list ahead of its months.
    onStep({ kind: 'uploading', done: plan.upload.length, total: plan.upload.length });
    const manifest: DeviceManifest = {
      schema: 1,
      deviceId: myId,
      name: me.deviceName,
      ownerInstall: me.installId,
      updatedAt: Date.now(),
      versionName: 'web',
      months: hashValues,
      // The web's settings live in the browser and have no Android
      // equivalent; a phone restoring as this device gets none.
      settings: {},
      ratings: null,
    };
    const written = await putDriveFile(
      token,
      `device-${myId}.json.gz`,
      await gzip(new TextEncoder().encode(JSON.stringify(manifest))),
      props({ [KIND]: KIND_DEVICE, [DEVICE_ID]: myId }),
      listing.manifests.get(myId)?.id ?? null,
    );
    me = { ...me, adoptedManifestAt: written.modifiedAt };
    listing = buildListing(await listDriveFiles(token));
  }

  const devices = await devicesOf(token, listing);
  const downloaded = await pull(token, listing, devices, myId, onStep);
  return { identity: me, uploaded, downloaded, devices, forkedTo };
}

/** Brings every other device's changed months down, and drops what has gone. */
async function pull(
  token: string,
  listing: Listing,
  devices: RemoteDevice[],
  myId: string,
  onStep: (step: SyncStep) => void,
): Promise<number> {
  let downloaded = 0;
  const held = new Map(readPeers().map((peer) => [peer.deviceId, peer]));
  // Gone from Drive, or now this browser's own partition.
  for (const id of [...held.keys()]) {
    if (id === myId || devices.every((d) => d.deviceId !== id)) {
      removePeer(id);
      held.delete(id);
    }
  }
  for (const device of devices.filter((d) => d.deviceId !== myId)) {
    const files = listing.months.get(device.deviceId) ?? new Map<string, DriveFile>();
    const plan = planPull(
      new Set(Object.keys(device.manifest.months)),
      Object.fromEntries([...files.entries()].map(([month, file]) => [month, file.md5])),
      held.get(device.deviceId)?.months ?? {},
    );
    const peer: PeerInfo = held.get(device.deviceId) ?? {
      deviceId: device.deviceId,
      name: device.name,
      updatedAt: device.updatedAt,
      months: {},
    };
    peer.name = device.name;
    peer.updatedAt = device.updatedAt;
    for (let i = 0; i < plan.download.length; i++) {
      const month = plan.download[i] as string;
      onStep({ kind: 'downloading', device: device.name, done: i, total: plan.download.length });
      const file = files.get(month) as DriveFile;
      const bytes = await gunzip(await downloadDriveFile(token, file.id));
      // Parsed before it is kept: a month this build can't read is left out
      // rather than breaking the Replay it would be added to.
      const bucket = decodeBucket(new TextDecoder().decode(bytes));
      if (bucket) {
        writePeerBucket(device.deviceId, bucket);
        peer.months[month] = file.md5 ?? '';
        downloaded++;
      }
    }
    for (const month of plan.drop) {
      removePeerBucket(device.deviceId, month);
      delete peer.months[month];
    }
    writePeers([
      ...readPeers().filter((p) => p.deviceId !== device.deviceId),
      peer,
    ]);
    held.set(device.deviceId, peer);
  }
  return downloaded;
}

// ---- Restore as -----------------------------------------------------------------

/**
 * Makes this browser [device]: its months replace this browser's, and this
 * install becomes the one that writes them.
 *
 * With [keepLocal] — a browser that has never synced, whose listening is in
 * no partition yet — this browser's own months are *added* to the adopted
 * ones rather than lost. Otherwise they already live in Drive under the
 * device this browser was until now, which stays there as a device of its
 * own, and would be counted twice if they were kept here too.
 */
export async function restoreAsDevice(
  token: string,
  identity: BackupIdentity,
  device: RemoteDevice,
  keepLocal: boolean,
  onStep: (step: SyncStep) => void,
): Promise<{ identity: BackupIdentity; months: number }> {
  const listing = buildListing(await listDriveFiles(token));
  const manifestFile = listing.manifests.get(device.deviceId);
  if (!manifestFile) throw new Error('That device is no longer in Google Drive');
  const manifest = await readManifest(token, manifestFile);
  const files = listing.months.get(device.deviceId) ?? new Map<string, DriveFile>();
  const months = Object.keys(manifest.months)
    .filter((month) => files.has(month))
    .sort();

  const remote = new Map<string, StoredBucket>();
  for (let i = 0; i < months.length; i++) {
    const month = months[i] as string;
    onStep({ kind: 'downloading', device: manifest.name, done: i, total: months.length });
    const bytes = await gunzip(await downloadDriveFile(token, (files.get(month) as DriveFile).id));
    const bucket = decodeBucket(new TextDecoder().decode(bytes));
    if (bucket) remote.set(month, bucket);
  }
  onStep({ kind: 'restoring' });

  const local = keepLocal
    ? new Map(readAllOwnBuckets().map((bucket) => [bucket.month, bucket]))
    : new Map<string, StoredBucket>();
  const combined: StoredBucket[] = [...new Set([...remote.keys(), ...local.keys()])].sort().map((month) => {
    const a = remote.get(month);
    const b = local.get(month);
    if (a && b) {
      // Counter by counter, the larger of the two rather than their sum: a
      // browser that has never synced can still hold an older copy of this
      // very device, and summing would count all of that twice.
      return plusBuckets(a, minusBuckets(b, a));
    }
    return (a ?? b) as StoredBucket;
  });
  for (const month of allMonths()) removeOwnBucket(month);
  for (const bucket of combined) writeOwnBucket(bucket);

  // What is in Drive for this partition is exactly what came down, so the
  // next sync uploads only what this browser adds to it.
  clearSyncedHashes();
  for (const [month, bucket] of remote) {
    const bytes = canonicalBytes(bucket);
    writeSyncedHash(month, await sha256Hex(bytes));
    writeSyncedBucket(month, new TextDecoder().decode(bytes));
  }
  removePeer(device.deviceId);

  return {
    identity: {
      ...identity,
      deviceId: device.deviceId,
      deviceName: manifest.name,
      adoptedManifestAt: manifestFile.modifiedAt,
    },
    months: combined.length,
  };
}

/** Deletes [device]'s files from Drive, so its listening leaves every Replay. */
export async function removeDevice(token: string, device: RemoteDevice): Promise<void> {
  const listing = buildListing(await listDriveFiles(token));
  for (const file of listing.months.get(device.deviceId)?.values() ?? []) {
    await deleteDriveFile(token, file.id);
  }
  const manifest = listing.manifests.get(device.deviceId);
  if (manifest) await deleteDriveFile(token, manifest.id);
  removePeer(device.deviceId);
}

// ---- Store + actions --------------------------------------------------------------

let running = false;

async function runGuarded<T>(block: () => Promise<T>): Promise<T | null> {
  if (running) return null;
  running = true;
  try {
    return await block();
  } finally {
    running = false;
  }
}

function isNeedsSignIn(error: unknown): boolean {
  return error instanceof DriveUnauthorized;
}

export const useBackup = create<BackupState>()((set, get) => {
  const updateSettings = (change: (s: BackupSettings) => BackupSettings): void => {
    const settings = change(get().settings);
    saveSettings(settings);
    set({ settings });
  };

  const runSync = async (push: boolean, interactive: boolean): Promise<void> => {
    const done = await runGuarded(async () => {
      const { settings } = get();
      if (!settings.account || !settings.identity.deviceId) return;
      set({ busy: true, progress: { kind: 'preparing' }, result: null });
      try {
        const token = interactive
          ? await requestDriveTokenInteractive()
          : await requestDriveTokenSilent().catch(() => requestDriveTokenInteractive());
        const report = await syncBackup(token, settings.identity, push, (step) => set({ progress: step }));
        const now = Date.now();
        updateSettings((s) => ({
          ...s,
          identity: report.identity,
          lastSyncAt: push ? now : s.lastSyncAt,
          lastPullAt: now,
          lastError: null,
          needsSignIn: false,
        }));
        set({
          devices: { kind: 'loaded', list: report.devices },
          result: { kind: 'synced', uploaded: report.uploaded, downloaded: report.downloaded },
        });
      } catch (e) {
        if (isNeedsSignIn(e)) {
          updateSettings((s) => ({ ...s, needsSignIn: true }));
        } else {
          const message = e instanceof Error ? e.message : 'Sync failed';
          updateSettings((s) => ({ ...s, lastError: message }));
          set({ result: { kind: 'failed', message, restoring: false } });
        }
      } finally {
        set({ busy: false, progress: null });
      }
    });
    void done;
  };

  return {
    settings: loadSettings(),
    devices: { kind: 'unknown' },
    progress: null,
    result: null,
    busy: false,

    setAutoSync: (on) => updateSettings((s) => ({ ...s, autoSync: on })),

    renameDevice: (name) => {
      const trimmed = name.trim().slice(0, 60);
      if (!trimmed) return;
      updateSettings((s) => ({ ...s, identity: { ...s.identity, deviceName: trimmed } }));
    },

    clearResult: () => set({ result: null }),

    connect: async () => {
      await runGuarded(async () => {
        set({ busy: true, result: null });
        try {
          const token = await requestDriveTokenInteractive();
          const profile = await driveProfile(token);
          const email = profile.email;
          if (!email) throw new Error("Couldn't tell which Google account that was");
          updateSettings((s) => ({
            ...s,
            account: { email, name: profile.name ?? '' },
            needsSignIn: false,
            lastError: null,
          }));
          await get().refreshDevices();
          const { settings } = get();
          if (settings.identity.deviceId == null) {
            // First device here: this browser becomes one of its own.
            const deviceName = deviceNameFallback();
            updateSettings((s) => ({
              ...s,
              identity: { ...s.identity, deviceId: newInstallId(), deviceName, adoptedManifestAt: null },
            }));
            // Directly, not through syncNow: this is already inside the guard.
            await runSync(true, false);
          }
        } catch (e) {
          const message = e instanceof Error ? e.message : 'Couldn’t connect to Google Drive';
          updateSettings((s) => ({ ...s, lastError: message }));
          set({ result: { kind: 'failed', message, restoring: false } });
        } finally {
          set({ busy: false });
        }
      });
    },

    disconnect: () => {
      const { settings } = get();
      const account = settings.account;
      if (!account) return;
      // The grant is withdrawn behind a fresh token; everything in Drive stays.
      void requestDriveTokenSilent()
        .then((token) => revokeDriveToken(token))
        .catch(() => {
          // No token to revoke with; the local state is gone either way.
        });
      updateSettings((s) => ({
        ...s,
        account: null,
        needsSignIn: false,
        lastError: null,
      }));
      writePeers([]);
      set({ devices: { kind: 'unknown' }, result: null });
    },

    refreshDevices: async () => {
      const { settings } = get();
      if (!settings.account) {
        set({ devices: { kind: 'unknown' } });
        return;
      }
      set({ devices: { kind: 'checking' } });
      try {
        const devices = await withToken((token) => listDevices(token));
        set({ devices: { kind: 'loaded', list: devices } });
      } catch (e) {
        if (isNeedsSignIn(e)) {
          updateSettings((s) => ({ ...s, needsSignIn: true }));
        } else {
          set({ devices: { kind: 'failed', message: e instanceof Error ? e.message : 'Couldn’t list devices' } });
        }
      }
    },

    syncNow: () => runSync(true, false),

    restoreAs: async (device) => {
      await runGuarded(async () => {
        const { settings } = get();
        if (!settings.account || settings.identity.deviceId == null) return;
        set({ busy: true, progress: { kind: 'preparing' }, result: null });
        try {
          const token = await requestDriveTokenSilent().catch(() => requestDriveTokenInteractive());
          const keepLocal = !hasSynced();
          const { identity, months } = await restoreAsDevice(token, settings.identity, device, keepLocal, (step) =>
            set({ progress: step }),
          );
          updateSettings((s) => ({ ...s, identity }));
          set({ result: { kind: 'restored', months, device: device.name } });
          await get().refreshDevices();
        } catch (e) {
          if (isNeedsSignIn(e)) {
            updateSettings((s) => ({ ...s, needsSignIn: true }));
          } else {
            const message = e instanceof Error ? e.message : 'Restore failed';
            set({ result: { kind: 'failed', message, restoring: true } });
          }
        } finally {
          set({ busy: false, progress: null });
        }
      });
    },

    remove: async (device) => {
      await runGuarded(async () => {
        const { settings } = get();
        if (!settings.account) return;
        set({ busy: true });
        try {
          await withToken((token) => removeDevice(token, device));
          if (device.deviceId === settings.identity.deviceId) {
            // Nothing is uploaded any more, so the next sync sends every month.
            clearSyncedHashes();
            updateSettings((s) => ({
              ...s,
              autoSync: false,
              lastSyncAt: 0,
              lastError: null,
              identity: { ...s.identity, adoptedManifestAt: null },
            }));
          }
          await get().refreshDevices();
        } catch (e) {
          if (isNeedsSignIn(e)) {
            updateSettings((s) => ({ ...s, needsSignIn: true }));
          } else {
            set({
              result: { kind: 'failed', message: e instanceof Error ? e.message : 'Couldn’t remove that device', restoring: false },
            });
          }
        } finally {
          set({ busy: false });
        }
      });
    },
  };
});

// ---- Background -------------------------------------------------------------------

const AFTER_PLAY_DELAY_MS = 10 * 60 * 1000;
const CATCH_UP_MS = 12 * 60 * 60 * 1000;

let autoSyncTimer: ReturnType<typeof setTimeout> | null = null;

/**
 * A play was just counted: with auto-sync on, one sync is pending a few
 * minutes out, so plays while it waits join it rather than queueing more.
 * Silent only — a background sync never pops a sheet.
 */
export function onPlayCounted(): void {
  if (autoSyncTimer) return;
  autoSyncTimer = setTimeout(() => {
    autoSyncTimer = null;
    void backgroundSync(true);
  }, AFTER_PLAY_DELAY_MS);
}

/**
 * Pulls other devices' listening when the tab comes back and it is more
 * than half a day old. Silent only.
 */
export function catchUpIfStale(): void {
  const { settings } = useBackup.getState();
  if (!settings.account || !settings.identity.deviceId || settings.needsSignIn) return;
  if (Date.now() - settings.lastPullAt < CATCH_UP_MS) return;
  void backgroundSync(false);
}

async function backgroundSync(push: boolean): Promise<void> {
  const { settings, busy } = useBackup.getState();
  if (busy || !settings.autoSync || !settings.account || !settings.identity.deviceId || settings.needsSignIn) return;
  const done = await runGuarded(async () => {
    try {
      const token = await requestDriveTokenSilent();
      const report = await syncBackup(token, settings.identity, push, () => {
        // Background: no progress bar.
      });
      const now = Date.now();
      const next: BackupSettings = {
        ...useBackup.getState().settings,
        identity: report.identity,
        lastSyncAt: push ? now : useBackup.getState().settings.lastSyncAt,
        lastPullAt: now,
        lastError: null,
        needsSignIn: false,
      };
      saveSettings(next);
      useBackup.setState({
        settings: next,
        devices: { kind: 'loaded', list: report.devices },
      });
    } catch (e) {
      if (isNeedsSignIn(e)) {
        const next: BackupSettings = { ...useBackup.getState().settings, needsSignIn: true };
        saveSettings(next);
        useBackup.setState({ settings: next });
      }
      // A background failure is silent: the page shows the last error when opened.
    }
  });
  void done;
}
