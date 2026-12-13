/** Build-time configuration, from Vite's `VITE_*` environment variables. */
export const config = {
  /** Pinned in development by the manifest `key` (web/extension/wxt.config.ts). */
  chromiumExtensionId: import.meta.env.VITE_EXTENSION_ID_CHROMIUM || DEV_EXTENSION_ID,
  /** The extension packages (web/extension: `pnpm package` copies them into public/downloads). */
  extensionChromeUrl: import.meta.env.VITE_EXTENSION_CHROME_URL || '/downloads/lyner-extension-chrome.zip',
  extensionFirefoxUrl: import.meta.env.VITE_EXTENSION_FIREFOX_URL || '/downloads/lyner-extension-firefox.zip',
  /** The version the zips above hold, for the "update available" notice. */
  extensionManifestUrl: import.meta.env.VITE_EXTENSION_MANIFEST_URL || '/downloads/extension.json',
  androidAppUrl: import.meta.env.VITE_ANDROID_APP_URL || 'https://lyner.pages.dev/',
  /** Lyner's Listen Together server. vite.config.ts refuses a production build without it. */
  partyServerUrl: import.meta.env.VITE_PARTY_SERVER_URL ?? '',
  /** The Souls/profile API origin (the Lyner site, lyner.pages.dev). */
  profileServerUrl: import.meta.env.VITE_PROFILE_SERVER_URL || 'https://lyner.pages.dev',
  /**
   * The Google OAuth web client id for Lyner profile sign-in (Google Identity
   * Services token client, drive.appdata scope — the same grant the Android
   * app's Drive backup uses). Empty until Pedro creates the web OAuth client
   * in Google Cloud Console and sets VITE_GOOGLE_CLIENT_ID (see web/README.md):
   * with no id the profile page shows how to finish the setup instead of a
   * sign-in button that could never work.
   */
  googleClientId: import.meta.env.VITE_GOOGLE_CLIENT_ID || '',
} as const;
