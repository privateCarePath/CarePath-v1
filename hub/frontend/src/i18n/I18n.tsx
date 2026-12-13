import { createContext, Fragment, useCallback, useContext, useEffect, useMemo, useState, type ReactNode } from 'react';
import { messages, type MessageKey } from './messages';

export type Locale = 'ar' | 'en';
type Vars = Record<string, ReactNode>;

interface I18nValue {
  locale: Locale;
  dir: 'rtl' | 'ltr';
  setLocale(locale: Locale): void;
  /** Plain string, for attributes and aria labels. Vars are inserted as text. */
  t(key: MessageKey, vars?: Record<string, string | number>): string;
}

const I18nContext = createContext<I18nValue | null>(null);
const STORAGE_KEY = 'carepath.locale';

function readStoredLocale(): Locale {
  try {
    return localStorage.getItem(STORAGE_KEY) === 'en' ? 'en' : 'ar';
  } catch {
    return 'ar';
  }
}

export function I18nProvider({ children, initialLocale }: { children: ReactNode; initialLocale?: Locale }) {
  const [locale, setLocaleState] = useState<Locale>(() => initialLocale ?? readStoredLocale());
  const dir = locale === 'ar' ? 'rtl' : 'ltr';

  useEffect(() => {
    document.documentElement.lang = locale;
    document.documentElement.dir = dir;
  }, [locale, dir]);

  const setLocale = useCallback((next: Locale) => {
    setLocaleState(next);
    try {
      localStorage.setItem(STORAGE_KEY, next);
    } catch {
      /* private mode: the choice lasts for this page only */
    }
  }, []);

  const value = useMemo<I18nValue>(
    () => ({
      locale,
      dir,
      setLocale,
      t: (key, vars) =>
        messages[locale][key].replace(/\{(\w+)\}/g, (_, name: string) => String(vars?.[name] ?? `{${name}}`)),
    }),
    [locale, dir, setLocale],
  );

  return <I18nContext.Provider value={value}>{children}</I18nContext.Provider>;
}

export function useI18n(): I18nValue {
  const ctx = useContext(I18nContext);
  if (!ctx) throw new Error('useI18n outside I18nProvider');
  return ctx;
}

/**
 * Renders a message with interpolated values. Every value is wrapped in <bdi dir="ltr">
 * (AUTH-CONTRACT §4) so codes, phones and times never reorder inside Arabic text.
 */
export function T({ k, vars }: { k: MessageKey; vars?: Vars }) {
  const { locale } = useI18n();
  const parts = messages[locale][k].split(/(\{\w+\})/g);
  return (
    <>
      {parts.map((part, i) => {
        const m = /^\{(\w+)\}$/.exec(part);
        if (!m) return <Fragment key={i}>{part}</Fragment>;
        return (
          <bdi key={i} dir="ltr" className="num">
            {vars?.[m[1]] ?? part}
          </bdi>
        );
      })}
    </>
  );
}
