/**
 * This browser's backup state, in localStorage — the web equivalent of the
 * phone's `bitchord_drive_backup` preferences plus its `listening`,
 * `listening-synced` and `listening-peers` folders.
 *
 * Own months are the only thing this browser ever uploads; other devices'
 * months are kept apart and added in only when the Replay is read, so
 * nothing downloaded here goes back up as this browser's and is counted
 * twice by everybody.
 */

import {
  decodeBucket,
  emptyBucket,
  type StoredBucket,
} from './buckets';

/** Who this browser is, as far as sync is concerned (see ReplaySync.kt). */
export interface BackupIdentity {
  installId: string;
  deviceId: string | null;
  deviceName: string;
  /** The manifest's Drive timestamp when this browser adopted [deviceId]. */
  adoptedManifestAt: string | null;
}

export interface BackupAccount {
  email: string;
  name: string;
}

export interface BackupSettings {
  account: BackupAccount | null;
  /** Sync a few minutes after a play is counted, while the site is open. */
  autoSync: boolean;
  lastSyncAt: number;
  /** When other devices' listening was last pulled down. */
  lastPullAt: number;
  /** Why the last attempt failed, until one succeeds. */
  lastError: string | null;
  /** The grant has gone — revoked, or the account removed — and only the page can ask again. */
  needsSignIn: boolean;
  identity: BackupIdentity;
}

export interface PeerInfo {
  deviceId: string;
  name: string;
  updatedAt: number;
  /** Month → Drive's MD5 of the copy held here, to skip unchanged ones. */
  months: Record<string, string>;
}

const IDENTITY_KEY = 'lyner:backup:identity';
const ACCOUNT_KEY = 'lyner:backup:account';
const SETTINGS_KEY = 'lyner:backup:settings';
const PEERS_KEY = 'lyner:backup:peers';

const ownKey = (month: string): string => `lyner:backup:own:${month}`;
const syncedKey = (month: string): string => `lyner:backup:synced:${month}`;
const peerKey = (deviceId: string, month: string): string => `lyner:backup:peer:${deviceId}:${month}`;

function readJson<T>(key: string): T | null {
  try {
    const raw = localStorage.getItem(key);
    if (!raw) return null;
    return JSON.parse(raw) as T;
  } catch {
    return null;
  }
}

function writeJson(key: string, value: unknown): void {
  try {
    localStorage.setItem(key, JSON.stringify(value));
  } catch {
    // Private mode and the like: the state just doesn't persist.
  }
}

function remove(key: string): void {
  try {
    localStorage.removeItem(key);
  } catch {
    // Nothing to forget.
  }
}

export function newInstallId(): string {
  if (typeof crypto !== 'undefined' && 'randomUUID' in crypto) return crypto.randomUUID();
  return `${Date.now().toString(36)}-${Math.random().toString(36).slice(2)}`;
}

export function loadIdentity(): BackupIdentity {
  const stored = readJson<BackupIdentity>(IDENTITY_KEY);
  const identity: BackupIdentity = {
    installId: stored?.installId || newInstallId(),
    deviceId: stored?.deviceId ?? null,
    deviceName: stored?.deviceName ?? '',
    adoptedManifestAt: stored?.adoptedManifestAt ?? null,
  };
  if (!stored || stored.installId !== identity.installId) saveIdentity(identity);
  return identity;
}

export function saveIdentity(identity: BackupIdentity): void {
  writeJson(IDENTITY_KEY, identity);
}

export function loadAccount(): BackupAccount | null {
  return readJson<BackupAccount>(ACCOUNT_KEY);
}

export function saveAccount(account: BackupAccount | null): void {
  if (account) writeJson(ACCOUNT_KEY, account);
  else remove(ACCOUNT_KEY);
}

export function loadSettings(): BackupSettings {
  const stored = readJson<Partial<BackupSettings>>(SETTINGS_KEY);
  return {
    account: stored?.account ?? loadAccount(),
    autoSync: stored?.autoSync ?? true,
    lastSyncAt: stored?.lastSyncAt ?? 0,
    lastPullAt: stored?.lastPullAt ?? 0,
    lastError: stored?.lastError ?? null,
    needsSignIn: stored?.needsSignIn ?? false,
    identity: loadIdentity(),
  };
}

export function saveSettings(settings: BackupSettings): void {
  writeJson(SETTINGS_KEY, {
    account: settings.account,
    autoSync: settings.autoSync,
    lastSyncAt: settings.lastSyncAt,
    lastPullAt: settings.lastPullAt,
    lastError: settings.lastError,
    needsSignIn: settings.needsSignIn,
  });
  saveIdentity(settings.identity);
  saveAccount(settings.account);
}

// ---- Own months ---------------------------------------------------------------

/** Every month this browser has listening in, oldest first. */
export function ownMonths(): string[] {
  const months: string[] = [];
  try {
    for (let i = 0; i < localStorage.length; i++) {
      const key = localStorage.key(i);
      if (key?.startsWith('lyner:backup:own:')) months.push(key.slice('lyner:backup:own:'.length));
    }
  } catch {
    return [];
  }
  return months.sort();
}

export function readOwnBucket(month: string): StoredBucket | null {
  const raw = (() => {
    try {
      return localStorage.getItem(ownKey(month));
    } catch {
      return null;
    }
  })();
  if (!raw) return null;
  return decodeBucket(raw);
}

export function writeOwnBucket(bucket: StoredBucket): void {
  writeJson(ownKey(bucket.month), bucket);
}

export function removeOwnBucket(month: string): void {
  remove(ownKey(month));
  remove(syncedKey(month));
  remove(`${syncedKey(month)}:bytes`);
}

export function readAllOwnBuckets(): StoredBucket[] {
  return ownMonths().map(readOwnBucket).filter((b): b is StoredBucket => b !== null);
}

/** The current month's bucket, creating it when there is nothing yet. */
export function openOwnBucket(month: string): StoredBucket {
  return readOwnBucket(month) ?? emptyBucket(month);
}

/** SHA-256 of the canonical bytes last uploaded for [month], or null. */
export function readSyncedHash(month: string): string | null {
  try {
    return localStorage.getItem(syncedKey(month));
  } catch {
    return null;
  }
}

export function writeSyncedHash(month: string, hash: string): void {
  try {
    localStorage.setItem(syncedKey(month), hash);
  } catch {
    // The next sync just uploads the month again.
  }
}

/** The last-uploaded copy of [month], for working out what changed since. */
export function readSyncedBucket(month: string): StoredBucket | null {
  try {
    const raw = localStorage.getItem(`${syncedKey(month)}:bytes`);
    return raw ? decodeBucket(raw) : null;
  } catch {
    return null;
  }
}

export function writeSyncedBucket(month: string, text: string): void {
  try {
    localStorage.setItem(`${syncedKey(month)}:bytes`, text);
  } catch {
    // The next sync just uploads the month again.
  }
}

/** Forgets what was last uploaded: a new partition starts from nothing. */
export function clearSyncedHashes(): void {
  for (const month of ownMonths()) {
    remove(syncedKey(month));
    remove(`${syncedKey(month)}:bytes`);
  }
}

/** Whether this browser has uploaded any listening as its current device. */
export function hasSynced(): boolean {
  try {
    for (let i = 0; i < localStorage.length; i++) {
      if (localStorage.key(i)?.startsWith('lyner:backup:synced:')) return true;
    }
  } catch {
    return false;
  }
  return false;
}

// ---- Peers --------------------------------------------------------------------

export function readPeers(): PeerInfo[] {
  const stored = readJson<Record<string, PeerInfo>>(PEERS_KEY);
  return stored ? Object.values(stored) : [];
}

export function writePeers(peers: PeerInfo[]): void {
  const record: Record<string, PeerInfo> = {};
  for (const peer of peers) record[peer.deviceId] = peer;
  writeJson(PEERS_KEY, record);
}

export function readPeerBucket(deviceId: string, month: string): StoredBucket | null {
  try {
    const raw = localStorage.getItem(peerKey(deviceId, month));
    return raw ? decodeBucket(raw) : null;
  } catch {
    return null;
  }
}

export function writePeerBucket(deviceId: string, bucket: StoredBucket): void {
  writeJson(peerKey(deviceId, bucket.month), bucket);
}

export function removePeerBucket(deviceId: string, month: string): void {
  remove(peerKey(deviceId, month));
}

export function removePeer(deviceId: string): void {
  writePeers(readPeers().filter((p) => p.deviceId !== deviceId));
  try {
    const prefix = `lyner:backup:peer:${deviceId}:`;
    const keys: string[] = [];
    for (let i = 0; i < localStorage.length; i++) {
      const key = localStorage.key(i);
      if (key?.startsWith(prefix)) keys.push(key);
    }
    keys.forEach(remove);
  } catch {
    // The index is gone; stray months are orphaned, not read.
  }
}

/** Every other device's copy of [month], for adding into a Replay. */
export function readPeerBuckets(month: string): StoredBucket[] {
  return readPeers()
    .map((peer) => readPeerBucket(peer.deviceId, month))
    .filter((b): b is StoredBucket => b !== null);
}

/** Every month with listening on this browser or any other synced to it. */
export function allMonths(): string[] {
  const months = new Set<string>(ownMonths());
  for (const peer of readPeers()) {
    for (const month of Object.keys(peer.months)) months.add(month);
  }
  return [...months].sort();
}
