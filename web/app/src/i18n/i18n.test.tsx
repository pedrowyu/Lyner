/** @vitest-environment happy-dom */
import { act } from 'react';
import { createRoot, type Root } from 'react-dom/client';
import { describe, expect, it } from 'vitest';
import {
  detectLocale,
  dictFor,
  LocaleProvider,
  matchLocale,
  resolveLocale,
  SUPPORTED_LOCALES,
  useLocale,
  type LocaleCode,
  type LocaleDict,
} from './index';

describe('matchLocale / resolveLocale', () => {
  it('matches exact tags', () => {
    expect(matchLocale('pt-BR')).toBe('pt-BR');
    expect(matchLocale('en-US')).toBe('en');
    expect(matchLocale('zh-TW')).toBe('zh');
  });

  it('matches the bare language', () => {
    expect(matchLocale('pt')).toBe('pt-BR');
    expect(matchLocale('es-MX')).toBe('es');
    expect(matchLocale('fr-CA')).toBe('fr');
  });

  it('falls back to English for unknown tags', () => {
    expect(matchLocale('xx')).toBeNull();
    expect(resolveLocale('xx')).toBe('en');
    expect(resolveLocale(null)).toBe('en');
  });
});

describe('detectLocale', () => {
  const store = (value: string | null) => ({
    getItem: () => value,
  });

  it('prefers the stored choice', () => {
    expect(detectLocale(store('pt-BR'), ['en'])).toBe('pt-BR');
  });

  it('ignores a stored value that is not a shipped locale', () => {
    expect(detectLocale(store('xx'), ['es'])).toBe('es');
  });

  it('uses the browser languages in order', () => {
    expect(detectLocale(store(null), ['xx', 'de-AT'])).toBe('de');
    expect(detectLocale(store(null), [])).toBe('en');
  });
});

/** Every leaf path of the dictionary, with whether it is a function (dynamic string). */
function leafPaths(dict: LocaleDict, prefix = ''): Map<string, 'function' | 'string'> {
  const out = new Map<string, 'function' | 'string'>();
  for (const [key, value] of Object.entries(dict)) {
    const path = prefix ? `${prefix}.${key}` : key;
    if (value !== null && typeof value === 'object') {
      for (const [sub, kind] of leafPaths(value as unknown as LocaleDict, path)) out.set(sub, kind);
    } else {
      out.set(path, typeof value === 'function' ? 'function' : 'string');
    }
  }
  return out;
}

describe('locale completeness', () => {
  it('ships at least 11 locales', () => {
    expect(SUPPORTED_LOCALES.length).toBeGreaterThanOrEqual(11);
  });

  it('every locale has exactly the same keys as English, with the same kinds', () => {
    const base = leafPaths(dictFor('en'));
    for (const { code } of SUPPORTED_LOCALES) {
      const mine = leafPaths(dictFor(code));
      expect([...mine.keys()].sort()).toEqual([...base.keys()].sort());
      for (const [path, kind] of base) {
        expect(mine.get(path), `${code}:${path}`).toBe(kind);
      }
    }
  });

  it('dynamic strings produce text in every locale', () => {
    for (const { code } of SUPPORTED_LOCALES) {
      const t = dictFor(code);
      expect(typeof t.settings.seconds(1)).toBe('string');
      expect(t.settings.seconds(1).length).toBeGreaterThan(0);
      expect(typeof t.lyrics.permissionNeed('KuGou', 2)).toBe('string');
      expect(typeof t.search.noResultsDetail('x')).toBe('string');
    }
  });
});

describe('LocaleProvider', () => {
  let setLocaleFn: ((code: LocaleCode) => void) | null = null;

  function Probe() {
    const { t, setLocale } = useLocale();
    setLocaleFn = setLocale;
    return (
      <span>
        {t.nav.home}|{t.settings.title}
      </span>
    );
  }

  it('renders English by default, switches to pt-BR, and updates <html lang>', () => {
    localStorage.clear();
    const container = document.createElement('div');
    document.body.appendChild(container);
    let root: Root | null = null;
    act(() => {
      root = createRoot(container);
      root.render(
        <LocaleProvider>
          <Probe />
        </LocaleProvider>,
      );
    });
    expect(container.textContent).toBe('Home|Settings');
    expect(document.documentElement.lang).toBe('en');

    act(() => {
      setLocaleFn?.('pt-BR');
    });
    expect(container.textContent).toBe('Início|Configurações');
    expect(document.documentElement.lang).toBe('pt-BR');
    expect(localStorage.getItem('lyner:locale')).toBe('pt-BR');

    act(() => {
      root?.unmount();
    });
    container.remove();
    document.documentElement.lang = 'en';
    localStorage.clear();
  });

  it('starts from the stored locale', () => {
    localStorage.setItem('lyner:locale', 'es');
    const container = document.createElement('div');
    document.body.appendChild(container);
    let root: Root | null = null;
    act(() => {
      root = createRoot(container);
      root.render(
        <LocaleProvider>
          <Probe />
        </LocaleProvider>,
      );
    });
    expect(container.textContent).toBe('Inicio|Ajustes');
    expect(document.documentElement.lang).toBe('es');
    act(() => {
      root?.unmount();
    });
    container.remove();
    document.documentElement.lang = 'en';
    localStorage.clear();
  });
});
