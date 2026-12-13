/**
 * A Google access token for the `drive.appdata` scope — the one scope the
 * backup needs, a folder only this app can see — through Google Identity
 * Services, as the profile sign-in already does (`googleAuth.ts`).
 *
 * The token is minted fresh for each sync and never stored. The silent
 * variant asks for no UI (`prompt: 'none'`): it only works while the grant
 * is still there, which is what lets a scheduled sync run with the tab
 * open and no sheet. When it can't — the grant was revoked, the account
 * removed — it rejects and the Backup page asks again with the sheet.
 */

import { config } from '@/config';
import { loadGis } from '@/data/profile/googleAuth';

/** The Drive scope the profile server checks the token against. */
const DRIVE_APPDATA_SCOPE = 'https://www.googleapis.com/auth/drive.appdata';

interface TokenClient {
  requestAccessToken: (options?: { prompt?: string }) => void;
}

interface TokenResponse {
  access_token?: string;
  error?: string;
  error_description?: string;
}

/** True when a web OAuth client id is configured and Drive sign-in can work. */
export function driveSignInConfigured(): boolean {
  return config.googleClientId.trim() !== '';
}

function requestToken(prompt: string): Promise<string> {
  const clientId = config.googleClientId.trim();
  if (!clientId) return Promise.reject(new Error('Google sign-in is not configured'));
  return loadGis().then(
    () =>
      new Promise<string>((resolve, reject) => {
        const oauth2 = window.google?.accounts?.oauth2;
        if (!oauth2) {
          reject(new Error('Google Identity Services failed to load'));
          return;
        }
        const client = oauth2.initTokenClient({
          client_id: clientId,
          scope: DRIVE_APPDATA_SCOPE,
          callback: (response) => {
            if (response.access_token) resolve(response.access_token);
            else reject(new Error(response.error_description ?? response.error ?? 'Google sign-in failed'));
          },
        });
        client.requestAccessToken({ prompt });
      }),
  );
}

/**
 * A token with no UI, when the grant is still there. Rejects when Google
 * needs the sheet — the caller asks interactively instead.
 */
export function requestDriveTokenSilent(): Promise<string> {
  return requestToken('none');
}

/** Opens Google's consent sheet and resolves with a fresh access token. */
export function requestDriveTokenInteractive(): Promise<string> {
  return requestToken('select_account');
}

/**
 * Withdraws the grant behind [token], as "Disconnect" promises. Best
 * effort: with no grant left to find a token for, there is nothing to do.
 */
export function revokeDriveToken(token: string): void {
  try {
    window.google?.accounts?.oauth2?.revoke(token);
  } catch {
    // The grant stays until Google is asked again; the local state is gone either way.
  }
}
