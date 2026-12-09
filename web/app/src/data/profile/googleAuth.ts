/**
 * Google sign-in for Lyner profiles, through Google Identity Services.
 *
 * The profile server (site/lib/profiles.js) only accepts a Google access
 * token and asks Drive's about.get whose it is — the same `drive.appdata`
 * grant the Android app's Drive backup already uses. On the web that token
 * comes from a GIS token client, which needs a *web* OAuth client id in
 * Google Cloud Console (the Android client can't serve a web origin).
 * The client id is build-time config (VITE_GOOGLE_CLIENT_ID); until Pedro
 * creates it, `googleClientId()` is empty and the profile page says so
 * instead of offering a sign-in that could never work.
 */

import { config } from '@/config';

/** The Drive scope the profile server checks the token against. */
const DRIVE_APPDATA_SCOPE = 'https://www.googleapis.com/auth/drive.appdata';

const GIS_SCRIPT = 'https://accounts.google.com/gsi/client';

interface TokenClient {
  requestAccessToken: (options?: { prompt?: string }) => void;
}

interface TokenResponse {
  access_token?: string;
  error?: string;
  error_description?: string;
}

interface GsiOauth2 {
  initTokenClient: (config: {
    client_id: string;
    scope: string;
    callback: (response: TokenResponse) => void;
  }) => TokenClient;
  /** Withdraws the grant behind a token. */
  revoke: (token: string, done?: () => void) => void;
}

declare global {
  interface Window {
    google?: { accounts: { oauth2: GsiOauth2 } };
  }
}

let scriptPromise: Promise<void> | null = null;

/** Loads the GIS script once; rejects when it can't be fetched. */
export function loadGis(): Promise<void> {
  if (typeof window === 'undefined') return Promise.reject(new Error('No window'));
  if (window.google?.accounts?.oauth2) return Promise.resolve();
  if (!scriptPromise) {
    scriptPromise = new Promise<void>((resolve, reject) => {
      const script = document.createElement('script');
      script.src = GIS_SCRIPT;
      script.async = true;
      script.defer = true;
      script.onload = () => resolve();
      script.onerror = () => {
        scriptPromise = null;
        reject(new Error('Google Identity Services failed to load'));
      };
      document.head.appendChild(script);
    });
  }
  return scriptPromise;
}

/** True when a web OAuth client id is configured and sign-in can work. */
export function googleSignInConfigured(): boolean {
  return config.googleClientId.trim() !== '';
}

/**
 * Opens Google's consent sheet and resolves with a fresh access token for
 * the drive.appdata scope. The token is used once (POST /api/profiles/session)
 * and never stored. Rejects when the user closes the sheet or denies access.
 */
export async function requestGoogleToken(): Promise<string> {
  const clientId = config.googleClientId.trim();
  if (!clientId) throw new Error('Google sign-in is not configured');
  await loadGis();
  const oauth2 = window.google?.accounts?.oauth2;
  if (!oauth2) throw new Error('Google Identity Services failed to load');
  return new Promise<string>((resolve, reject) => {
    const client = oauth2.initTokenClient({
      client_id: clientId,
      scope: DRIVE_APPDATA_SCOPE,
      callback: (response) => {
        if (response.access_token) resolve(response.access_token);
        else reject(new Error(response.error_description ?? response.error ?? 'Google sign-in failed'));
      },
    });
    // Always show the account picker: the profile may belong to a Google
    // account other than the browser's default, as on the phone.
    client.requestAccessToken({ prompt: 'select_account' });
  });
}
