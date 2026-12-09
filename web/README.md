# Lyner Web

The web player and its companion browser extension. The plan, and the decisions behind it, are in [`docs/web-app-build-prompt.md`](../docs/web-app-build-prompt.md).

| Package | What it is |
|---|---|
| `app/` | The site: Vite, React 19, TypeScript, React Router, TanStack Query, Zustand, Tailwind CSS v4 |
| `extension/` | Manifest V3 extension for Chromium and Firefox, built with WXT |
| `shared/` | The page ↔ extension bridge contract and client, used by both |
| `docs/` | `apple-music-dom.md` (the design measurements), `kira-notes.md` (how the reference YouTube web client plays), `youtube-playback.md`, `youtube-signin.md`, `queue-and-player.md`, `lyrics.md`, `spotify-and-discord.md` |
| `fixtures/` | Real captured responses for parser tests (see its README) |
| `scripts/` | `capture-fixtures.mjs` |

## Setup

Node 22 or newer. pnpm comes through corepack, so nothing needs a global install:

```bash
corepack pnpm --dir web install
```

## Run the site

```bash
corepack pnpm --dir web/app dev
```

It serves on `http://localhost:5173`, and only there (`strictPort`): the extension trusts that exact origin.

## Run the extension

Build both targets:

```bash
corepack pnpm --dir web/extension build
```

- **Chrome, Edge, Brave:** `chrome://extensions` → Developer mode → *Load unpacked* → `web/extension/.output/chrome-mv3`. The id is always `pkddffeebcmhhanjcigilehaeonkkfih`, pinned by the manifest `key` (`extension/dev-key/`), so the site finds it without configuration.
- **Firefox:** `about:debugging#/runtime/this-firefox` → *Load Temporary Add-on* → `web/extension/.output/firefox-mv3/manifest.json`.

To offer the extension as a download from the site's Extension page, package it:

```bash
corepack pnpm --dir web/extension package
```

This builds both targets and writes three files to `app/public/downloads/` (git-ignored):

- `lyner-extension-chrome.zip` and `lyner-extension-firefox.zip`. Each holds a single folder (`lyner-extension-<browser>/`), so extracting it in place leaves one folder to load unpacked.
- `extension.json`, with the version. The site compares it with the installed extension's version and shows **Update** in the sidebar and an update row on the Extension page when the zip is newer. Bump `version` in `extension/package.json` to publish an update.

`VITE_EXTENSION_CHROME_URL`, `VITE_EXTENSION_FIREFOX_URL` and `VITE_EXTENSION_MANIFEST_URL` override those links, for example to point at store listings.

The toolbar icons (`extension/public/icon/`) are rendered from `app/public/favicon.svg` by `corepack pnpm --dir web/extension icons`.

Then open `http://localhost:5173/extension`. It shows "Installed", with the version and the transport: **Direct** on Chromium (`externally_connectable`), **Page relay** on Firefox (content script).

## Configuration

| Variable | Where | Default |
|---|---|---|
| `LYNER_SITE_ORIGINS` | extension build | `https://lyner-web.pages.dev,http://localhost:5173` (store builds leave out localhost). Comma-separated origins the extension serves; replaces the default. The player lives at `https://lyner-web.pages.dev` (Cloudflare Pages project `lyner-web`) |
| `LYNER_STORE_BUILD=1` | extension build | Leaves out the dev `key` for a Chrome Web Store upload |
| `VITE_EXTENSION_ID_CHROMIUM` | app (`app/.env.local`) | The pinned dev id. Set it for a store-built extension |
| `VITE_ANDROID_APP_URL` | app | The Lyner site (https://lyner.pages.dev/) |
| `VITE_PARTY_SERVER_URL` | app (`app/.env.local`, Pages env) | None. The Listen Together server; `vite build` fails without it. Lyner has no Party server of its own yet — use the same one the Android app ships with, `https://bitchord-listen-together.onrender.com`, until a Lyner-owned server exists |
| `VITE_PROFILE_SERVER_URL` | app | `https://lyner.pages.dev`. The Souls/profile API origin (the Lyner site) |
| `VITE_GOOGLE_CLIENT_ID` | app (`app/.env.local`, Pages env) | None. The Google OAuth **web** client id for Lyner profile sign-in. Without it the profile page still shows public profiles and search, but sign-in shows a "not set up yet" notice instead of a button. See below |

### Lyner profile sign-in (Google)

The profile server only accepts a Google access token and asks Drive's
`about.get` whose it is — the same `drive.appdata` grant the Android app's
Drive backup already uses. On the web that token comes from a Google Identity
Services token client, which needs its own **web** OAuth client (the Android
client can't serve a web origin). One-time setup in the same Google Cloud
project the Android app uses:

1. **APIs & Services → Credentials → Create Credentials → OAuth client ID → Web application.**
2. **Authorised JavaScript origins:** add `https://lyner-web.pages.dev` (and
   `http://localhost:5173` for local development).
3. **OAuth consent screen:** add the scope
   `https://www.googleapis.com/auth/drive.appdata` (the same scope the Android
   app uses). While the consent screen is in testing mode, add the Google
   accounts that will sign in as test users; publishing it removes that step.
4. Copy the client id (it ends in `.apps.googleusercontent.com`) into the
   Cloudflare Pages project `lyner-web` → Settings → Environment variables as
   `VITE_GOOGLE_CLIENT_ID`, then redeploy. For local development put it in
   `app/.env.local` instead.

The client id is public by design (it ships in the page's JavaScript); the
secret stays in Google — there is no client secret for this flow.

## Deploy (Cloudflare Pages)

> Live at https://lyner-web.pages.dev (Cloudflare Pages project `lyner-web`,
> same Cloudflare account as the `lyner` site project). If the player ever
> moves, point `web/extension/site.config.ts` at its new origin
> (or set `LYNER_SITE_ORIGINS` at extension build time).

| Setting | Value |
| --- | --- |
| Root directory | `web` |
| Build command | `pnpm build:site` |
| Output directory | `app/dist` |
| Environment | `NODE_VERSION=22`, `VITE_PARTY_SERVER_URL` |

`build:site` packages the extension first, so each deploy publishes the zips and `downloads/extension.json` with the version from `web/extension/package.json`. The Extension page polls that file and offers the update when it's newer than the installed one. Bump that version to make an update show.

## Checks

```bash
corepack pnpm --dir web -r typecheck
corepack pnpm --dir web/app build
```
