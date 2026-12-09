/**
 * What Lyner asks of Google Drive — list its files, write one, read one,
 * delete one — as plain REST calls into the hidden `appDataFolder`, mirroring
 * the phone's `DriveApi.kt`. Every file is small: a device's manifest, or
 * one month of one device's listening, gzipped to tens of kilobytes.
 *
 * The token comes from Google Identity Services with the `drive.appdata`
 * scope (see `driveAuth.ts`); it is never stored. The same scope is what the
 * Lyner profile sign-in already asks for.
 */

/** Drive refused the token: the caller mints another and tries once more. */
export class DriveUnauthorized extends Error {
  constructor() {
    super('Google Drive refused the sign-in');
    this.name = 'DriveUnauthorized';
  }
}

export class DriveError extends Error {
  readonly code: number;

  constructor(code: number, message: string) {
    super(message);
    this.name = 'DriveError';
    this.code = code;
  }
}

/** One file in the app folder. */
export interface DriveFile {
  id: string;
  name: string;
  /** Drive's MD5 of the stored bytes — changes exactly when the file does. */
  md5: string | null;
  modifiedAt: string;
  sizeBytes: number;
  properties: Record<string, string>;
}

export interface DriveProfile {
  email: string | null;
  name: string | null;
}

const API = 'https://www.googleapis.com/drive/v3';
const UPLOAD = 'https://www.googleapis.com/upload/drive/v3';
const FIELDS = 'id,name,md5Checksum,modifiedTime,size,appProperties';

/** Whose Drive the token is for: shown on the screen, and kept to pin the account. */
export async function driveProfile(token: string): Promise<DriveProfile> {
  const url = `${API}/about?fields=${encodeURIComponent('user(emailAddress,displayName)')}`;
  const body = await fetchJson(url, token);
  const user = (body as { user?: Record<string, unknown> }).user;
  return {
    email: typeof user?.emailAddress === 'string' ? user.emailAddress : null,
    name: typeof user?.displayName === 'string' ? user.displayName : null,
  };
}

/** Every file in this account's app folder, following Drive's pages. */
export async function listDriveFiles(token: string): Promise<DriveFile[]> {
  const files: DriveFile[] = [];
  let page: string | null = null;
  do {
    const params = new URLSearchParams({
      spaces: 'appDataFolder',
      q: 'trashed = false',
      fields: `nextPageToken,files(${FIELDS})`,
      pageSize: '1000',
    });
    if (page) params.set('pageToken', page);
    const body = await fetchJson(`${API}/files?${params}`, token);
    const listed = (body as { files?: unknown[] }).files ?? [];
    for (const item of listed) {
      const file = toDriveFile(item);
      if (file) files.push(file);
    }
    const next = (body as { nextPageToken?: unknown }).nextPageToken;
    page = typeof next === 'string' ? next : null;
  } while (page);
  return files;
}

/**
 * Writes [bytes] as [name], over [existingId] when there is one. The
 * [properties] are what other devices find it by without opening it.
 */
export async function putDriveFile(
  token: string,
  name: string,
  bytes: Uint8Array,
  properties: Record<string, string>,
  existingId: string | null,
): Promise<DriveFile> {
  const metadata: Record<string, unknown> = {
    name,
    mimeType: 'application/gzip',
    appProperties: properties,
  };
  if (!existingId) metadata.parents = ['appDataFolder'];
  const boundary = `lyner-${Date.now().toString(36)}-${Math.random().toString(36).slice(2)}`;
  const head = `--${boundary}\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n${JSON.stringify(metadata)}\r\n--${boundary}\r\nContent-Type: application/gzip\r\n\r\n`;
  const tail = `\r\n--${boundary}--\r\n`;
  const body = new Blob([
    head,
    bytes as BlobPart,
    tail,
  ]);
  const base = existingId ? `${UPLOAD}/files/${encodeURIComponent(existingId)}` : `${UPLOAD}/files`;
  const url = `${base}?uploadType=multipart&fields=${encodeURIComponent(FIELDS)}`;
  const response = await fetch(url, {
    method: existingId ? 'PATCH' : 'POST',
    headers: {
      Authorization: `Bearer ${token}`,
      'Content-Type': `multipart/related; boundary=${boundary}`,
    },
    body,
  });
  const file = toDriveFile(await readJson(response));
  if (!file) throw new Error("Drive's reply had no file in it");
  return file;
}

/** The whole of file [id]. */
export async function downloadDriveFile(token: string, id: string): Promise<Uint8Array> {
  const response = await fetch(`${API}/files/${encodeURIComponent(id)}?alt=media`, {
    headers: { Authorization: `Bearer ${token}` },
  });
  await throwIfError(response);
  return new Uint8Array(await response.arrayBuffer());
}

/** Deletes file [id]. Already gone counts as done. */
export async function deleteDriveFile(token: string, id: string): Promise<void> {
  const response = await fetch(`${API}/files/${encodeURIComponent(id)}`, {
    method: 'DELETE',
    headers: { Authorization: `Bearer ${token}` },
  });
  if (response.ok || response.status === 404) return;
  await throwIfError(response);
}

// ---- Plumbing ---------------------------------------------------------------

async function fetchJson(url: string, token: string): Promise<unknown> {
  const response = await fetch(url, { headers: { Authorization: `Bearer ${token}` } });
  return readJson(response);
}

async function readJson(response: Response): Promise<unknown> {
  await throwIfError(response);
  return (await response.json()) as unknown;
}

async function throwIfError(response: Response): Promise<void> {
  if (response.ok) return;
  if (response.status === 401) throw new DriveUnauthorized();
  if (response.status >= 500) {
    throw new Error(`Google Drive is having trouble (HTTP ${response.status})`);
  }
  const message = await errorMessage(response);
  throw new DriveError(response.status, message ?? `Google Drive said no (HTTP ${response.status})`);
}

async function errorMessage(response: Response): Promise<string | null> {
  try {
    const body = (await response.clone().json()) as { error?: { message?: unknown } };
    const message = body.error?.message;
    return typeof message === 'string' ? message : null;
  } catch {
    return null;
  }
}

function toDriveFile(item: unknown): DriveFile | null {
  if (!item || typeof item !== 'object') return null;
  const v = item as Record<string, unknown>;
  if (typeof v.id !== 'string' || !v.id) return null;
  const props: Record<string, string> = {};
  const rawProps = v.appProperties;
  if (rawProps && typeof rawProps === 'object') {
    for (const [k, val] of Object.entries(rawProps as Record<string, unknown>)) {
      if (typeof val === 'string') props[k] = val;
    }
  }
  return {
    id: v.id,
    name: typeof v.name === 'string' ? v.name : '',
    md5: typeof v.md5Checksum === 'string' ? v.md5Checksum : null,
    modifiedAt: typeof v.modifiedTime === 'string' ? v.modifiedTime : '',
    sizeBytes: typeof v.size === 'string' ? Number(v.size) || 0 : 0,
    properties: props,
  };
}
