/** The web player's production origin. */
export const PRODUCTION_ORIGIN = 'https://lyner-web.pages.dev';

/** The Vite dev server (web/app/vite.config.ts pins the port). */
const DEV_ORIGIN = 'http://localhost:5173';

/**
 * The web app origins this extension serves. Every message is checked against
 * this list, and it becomes externally_connectable (Chromium), the relay's
 * content-script matches (Firefox) and the DNR rules' initiatorDomains.
 *
 * lyner-web.pages.dev always, and the dev server too except in a store build
 * (LYNER_STORE_BUILD=1), so a published extension never answers a page on
 * localhost. LYNER_SITE_ORIGINS (comma-separated) replaces the list. The
 * first origin is the one the popup and homepage_url link to.
 *
 * NOTE: the player lives at lyner-web.pages.dev (Cloudflare Pages project
 * `lyner-web`). lyner.pages.dev is the Lyner site's origin (Souls) and is
 * not served by the extension. Set LYNER_SITE_ORIGINS at extension build
 * time to override.
 */
export const SITE_ORIGINS: string[] = (
  process.env.LYNER_SITE_ORIGINS ??
  [PRODUCTION_ORIGIN, ...(process.env.LYNER_STORE_BUILD === '1' ? [] : [DEV_ORIGIN])].join(',')
)
  .split(',')
  .map((o) => o.trim().replace(/\/+$/, ''))
  .filter(Boolean);

/**
 * Match patterns can't carry a port, so `http://localhost:5173` becomes
 * `http://localhost/*`. The exact origin, port included, is still enforced at
 * runtime against SITE_ORIGINS.
 */
export function matchPatternsFor(origins: string[]): string[] {
  return [...new Set(origins.map((o) => {
    const url = new URL(o);
    return `${url.protocol}//${url.hostname}/*`;
  }))];
}
