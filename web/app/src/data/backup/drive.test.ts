import { afterEach, describe, expect, it, vi } from 'vitest';
import {
  deleteDriveFile,
  downloadDriveFile,
  driveProfile,
  listDriveFiles,
  putDriveFile,
} from './drive';

function mockFetch(handler: (url: string, init?: RequestInit) => Response | Promise<Response>) {
  const fetchMock = vi.fn((url: string, init?: RequestInit) => Promise.resolve(handler(url, init)));
  vi.stubGlobal('fetch', fetchMock as unknown as typeof fetch);
  return fetchMock;
}

function jsonResponse(status: number, body: unknown): Response {
  return new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } });
}

afterEach(() => {
  vi.unstubAllGlobals();
  vi.restoreAllMocks();
});

describe('drive client', () => {
  it('reads the account from about.get', async () => {
    const fetchMock = mockFetch((url) => {
      expect(url).toContain('/drive/v3/about');
      expect(url).toContain('user(emailAddress%2CdisplayName)');
      return jsonResponse(200, { user: { emailAddress: 'ana@example.test', displayName: 'Ana' } });
    });
    const profile = await driveProfile('token-1');
    expect(profile.email).toBe('ana@example.test');
    expect(profile.name).toBe('Ana');
    const init = fetchMock.mock.calls[0]?.[1] as RequestInit;
    expect((init.headers as Record<string, string>).Authorization).toBe('Bearer token-1');
  });

  it('lists the app folder and follows pages', async () => {
    const seen: string[] = [];
    mockFetch((url) => {
      seen.push(url);
      if (url.includes('pageToken=next')) {
        return jsonResponse(200, { files: [{ id: '2', name: 'device-b.json.gz', appProperties: { kind: 'device', deviceId: 'b' } }] });
      }
      return jsonResponse(200, {
        nextPageToken: 'next',
        files: [{ id: '1', name: 'replay-a-2026-11.json.gz', md5Checksum: 'abc', modifiedTime: '2026-12-01T00:00:00Z', size: '123', appProperties: { kind: 'replay', deviceId: 'a', month: '2026-11' } }],
      });
    });
    const files = await listDriveFiles('token-1');
    expect(files).toHaveLength(2);
    expect(files[0]?.properties).toEqual({ kind: 'replay', deviceId: 'a', month: '2026-11' });
    expect(files[0]?.md5).toBe('abc');
    expect(files[0]?.sizeBytes).toBe(123);
    expect(seen[0]).toContain('spaces=appDataFolder');
    expect(seen[0]).toContain('trashed+%3D+false');
  });

  it('uploads a new file as multipart/related in the app folder', async () => {
    let contentType = '';
    let bodyText = '';
    mockFetch(async (url, init) => {
      contentType = (init?.headers as Record<string, string>)['Content-Type'] ?? '';
      bodyText = await (init?.body as Blob).text();
      expect(url).toContain('/upload/drive/v3/files?uploadType=multipart');
      expect(init?.method).toBe('POST');
      return jsonResponse(200, { id: '9', name: 'replay-web-2026-12.json.gz', modifiedTime: '2026-12-08T00:00:00Z', size: '42', appProperties: { kind: 'replay', deviceId: 'web', month: '2026-12' } });
    });
    const file = await putDriveFile('token-1', 'replay-web-2026-12.json.gz', new Uint8Array([1, 2, 3]), { kind: 'replay', deviceId: 'web', month: '2026-12' }, null);
    expect(file.id).toBe('9');
    expect(contentType).toContain('multipart/related; boundary=');
    expect(bodyText).toContain('"name":"replay-web-2026-12.json.gz"');
    expect(bodyText).toContain('"parents":["appDataFolder"]');
    expect(bodyText).toContain('"appProperties":{"kind":"replay","deviceId":"web","month":"2026-12"}');
    expect(bodyText).toContain('Content-Type: application/gzip');
  });

  it('updates an existing file with PATCH and no parents', async () => {
    let bodyText = '';
    let method = '';
    mockFetch(async (_url, init) => {
      method = init?.method ?? '';
      bodyText = await (init?.body as Blob).text();
      return jsonResponse(200, { id: '9', name: 'device-web.json.gz', modifiedTime: '2026-12-08T00:00:00Z', size: '42', appProperties: { kind: 'device', deviceId: 'web' } });
    });
    await putDriveFile('token-1', 'device-web.json.gz', new Uint8Array([1]), { kind: 'device', deviceId: 'web' }, '9');
    expect(method).toBe('PATCH');
    expect(bodyText).not.toContain('appDataFolder');
  });

  it('downloads bytes and treats a missing delete as done', async () => {
    mockFetch((url, init) => {
      if (url.includes('alt=media')) return new Response(new Uint8Array([4, 5, 6]), { status: 200 });
      if (init?.method === 'DELETE') return new Response(null, { status: 404 });
      return jsonResponse(404, {});
    });
    const bytes = await downloadDriveFile('token-1', 'file-1');
    expect([...bytes]).toEqual([4, 5, 6]);
    await expect(deleteDriveFile('token-1', 'gone')).resolves.toBeUndefined();
  });

  it('turns a 401 into DriveUnauthorized', async () => {
    mockFetch(() => jsonResponse(401, { error: { message: 'Invalid Credentials' } }));
    await expect(driveProfile('stale')).rejects.toThrow('Google Drive refused the sign-in');
  });
});
