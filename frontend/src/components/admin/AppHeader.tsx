import type { ReactNode } from 'react';
import { NavLink } from 'react-router-dom';
import { useI18n } from '../../i18n/I18n';
import { IconHeart, IconSignOut } from './Icons';

export interface NavItem {
  to: string;
  label: string;
  icon: ReactNode;
  /** Active only on this exact path, not the paths under it. */
  end?: boolean;
  /** A number after the label, left out at 0; `countLabel` is what is read aloud for it. */
  count?: number;
  countLabel?: string;
}

function initials(name: string): string {
  const words = name.replace(/^(dr|د)\.?\s+/i, '').trim().split(/\s+/).filter(Boolean);
  return words
    .slice(0, 2)
    .map((w) => w[0])
    .join('')
    .toUpperCase();
}

/**
 * The bar across the top of every admin screen: brand and nav on the start side; language,
 * the signed-in person and sign-out on the end side. On phones the nav is under it: it scrolls
 * sideways, or with `wrap`, for a short one, goes on in a second line, so no page is out of sight.
 */
export function AppHeader({
  brandSub,
  nav,
  wrap = false,
  person,
  onSignOut,
}: {
  brandSub?: string;
  nav: NavItem[];
  wrap?: boolean;
  /** With `to`, the name leads to that person's own page. */
  person: { name: string; detail: string; to?: string } | null;
  onSignOut: () => void;
}) {
  const { t, locale, setLocale } = useI18n();
  const who = person && (
    <>
      <span className="avatar" aria-hidden="true">
        {initials(person.name)}
      </span>
      <span className="app-person-text">
        <span className="app-person-name">{person.name}</span>
        <span className="app-person-detail">{person.detail}</span>
      </span>
    </>
  );
  return (
    <header className="app-header">
      <div className="app-brand">
        <IconHeart />
        <span className="app-brand-text">
          <span className="app-brand-name">CarePath</span>
          {brandSub && <span className="app-brand-sub">{brandSub}</span>}
        </span>
      </div>

      <nav className={wrap ? 'app-nav app-nav-wrap' : 'app-nav'} aria-label={t('admin.nav.label')}>
        {nav.map((item) => (
          <NavLink key={item.to} to={item.to} end={item.end} className="app-nav-item">
            {item.icon}
            <span>{item.label}</span>
            {!!item.count && (
              <>
                <bdi className="nav-count num" dir="ltr" aria-hidden="true">
                  {item.count}
                </bdi>
                <span className="visually-hidden">{item.countLabel}</span>
              </>
            )}
          </NavLink>
        ))}
      </nav>

      <div className="app-person">
        <div className="lang-switch">
          <button type="button" className="lang-opt" aria-pressed={locale === 'ar'} lang="ar" onClick={() => setLocale('ar')}>
            {t('admin.lang.ar')}
          </button>
          <span aria-hidden="true">/</span>
          <button type="button" className="lang-opt" aria-pressed={locale === 'en'} lang="en" onClick={() => setLocale('en')}>
            {t('admin.lang.en')}
          </button>
        </div>
        {person?.to ? (
          // On a phone the name is hidden, and "My account" shows under the initials instead.
          <NavLink to={person.to} className="app-person-link">
            {who}
            <span className="app-person-own">{t('account.title')}</span>
          </NavLink>
        ) : (
          who
        )}
        <button type="button" className="btn btn-ghost app-signout" onClick={onSignOut}>
          <IconSignOut />
          <span>{t('admin.signOut')}</span>
        </button>
      </div>
    </header>
  );
}
