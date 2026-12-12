import { createContext, createElement, useCallback, useContext, useEffect, useMemo, useState, type ReactNode } from 'react';
import { de } from './locales/de';
import { en, type LocaleDict } from './locales/en';
import { es } from './locales/es';
import { fr } from './locales/fr';
import { hi } from './locales/hi';
import { it } from './locales/it';
import { ja } from './locales/ja';
import { ko } from './locales/ko';
import { ptBR } from './locales/pt-BR';
import { ru } from './locales/ru';
import { tr } from './locales/tr';
import { zh } from './locales/zh';

export type { LocaleDict } from './locales/en';

/**
 * Why a hand-rolled typed dictionary instead of react-i18next:
 * - Zero new dependencies and no React 19 / TypeScript 7 compatibility risk.
 * - Compile-time completeness: every locale is typed `LocaleDict`, so a
 *   missing key is a type error, not a silent English fallback at runtime.
 * - The app's needs are small: static strings plus a few interpolations,
 *   which are functions in the dictionary so each language keeps its own
 *   word order and plurals (see ru.ts). No ICU/plural machinery needed.
 * Adding a language is a new file in locales/ plus one line below.
 */
export const SUPPORTED_LOCALES = [
  { code: 'en', label: 'English', dict: en },
  { code: 'pt-BR', label: 'Português (Brasil)', dict: ptBR },
  { code: 'es', label: 'Español', dict: es },
  { code: 'de', label: 'Deutsch', dict: de },
  { code: 'fr', label: 'Français', dict: fr },
  { code: 'it', label: 'Italiano', dict: it },
  { code: 'ja', label: '日本語', dict: ja },
  { code: 'ko', label: '한국어', dict: ko },
  { code: 'zh', label: '中文', dict: zh },
  { code: 'ru', label: 'Русский', dict: ru },
  { code: 'tr', label: 'Türkçe', dict: tr },
  { code: 'hi', label: 'हिन्दी', dict: hi },
] as const;

export type LocaleCode = (typeof SUPPORTED_LOCALES)[number]['code'];

export const LOCALE_KEY = 'lyner:locale';

export function dictFor(code: LocaleCode): LocaleDict {
  return SUPPORTED_LOCALES.find((l) => l.code === code)?.dict ?? en;
}

function isLocaleCode(value: string | null | undefined): value is LocaleCode {
  return SUPPORTED_LOCALES.some((l) => l.code === value);
}

/**
 * Match a BCP 47 tag to a shipped locale: exact match first ('pt-BR'),
 * then the bare language ('pt' → 'pt-BR', 'zh-TW' → 'zh'), else null.
 * 'zh' ships Simplified only; Traditional users get Simplified for now.
 */
export function matchLocale(tag: string | null | undefined): LocaleCode | null {
  if (!tag) return null;
  const lower = tag.toLowerCase();
  const exact = SUPPORTED_LOCALES.find((l) => l.code.toLowerCase() === lower);
  if (exact) return exact.code;
  const lang = lower.split('-')[0];
  const byLang = SUPPORTED_LOCALES.find((l) => l.code.toLowerCase() === lang || l.code.toLowerCase().startsWith(`${lang}-`));
  return byLang?.code ?? null;
}

export function resolveLocale(tag: string | null | undefined): LocaleCode {
  return matchLocale(tag) ?? 'en';
}

/** The stored choice wins; otherwise the browser's languages, in order; else English. */
export function detectLocale(
  // No storage passed: the real localStorage when there is one, so the
  // provider honours the stored choice (an explicit null means "none").
  storage: Pick<Storage, 'getItem'> | null = typeof localStorage !== 'undefined' ? localStorage : null,
  languages?: readonly string[] | null,
): LocaleCode {
  let stored: string | null = null;
  try {
    stored = storage?.getItem(LOCALE_KEY) ?? null;
  } catch {
    stored = null;
  }
  if (isLocaleCode(stored)) return stored;
  const langs =
    languages ??
    (typeof navigator !== 'undefined'
      ? (navigator.languages?.length ? navigator.languages : [navigator.language])
      : []);
  for (const lang of langs) {
    const match = matchLocale(lang);
    if (match) return match;
  }
  return 'en';
}

/** Set <html lang> now, before the first render, so there is no flash of lang="en". */
export function initLocale(): void {
  document.documentElement.lang = detectLocale(
    typeof localStorage !== 'undefined' ? localStorage : null,
  );
}

interface LocaleContextValue {
  locale: LocaleCode;
  setLocale: (code: LocaleCode) => void;
  t: LocaleDict;
}

const LocaleContext = createContext<LocaleContextValue | null>(null);

export function LocaleProvider({ children }: { children: ReactNode }) {
  const [locale, setLocaleState] = useState<LocaleCode>(() => detectLocale());
  const setLocale = useCallback((code: LocaleCode) => {
    setLocaleState(code);
    try {
      localStorage.setItem(LOCALE_KEY, code);
    } catch {
      // Private mode and the like: the choice just doesn't persist.
    }
  }, []);
  useEffect(() => {
    document.documentElement.lang = locale;
  }, [locale]);
  const value = useMemo<LocaleContextValue>(
    () => ({ locale, setLocale, t: dictFor(locale) }),
    [locale, setLocale],
  );
  // createElement (not JSX) so this module stays a plain .ts file: it is
  // imported from .ts modules too, which the node tsconfig (no jsx) must
  // also typecheck.
  return createElement(LocaleContext.Provider, { value }, children);
}

export function useLocale(): LocaleContextValue {
  const ctx = useContext(LocaleContext);
  if (!ctx) throw new Error('useLocale must be used inside LocaleProvider');
  return ctx;
}

/** The active dictionary: `const t = useT()` then `t.nav.home`, `t.settings.title`, … */
export function useT(): LocaleDict {
  return useLocale().t;
}
