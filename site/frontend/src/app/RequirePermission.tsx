import type { ReactNode } from 'react';
import { Link } from 'react-router-dom';
import { useAuth } from '../auth/AuthContext';
import { can, departmentName } from '../config/screens';
import { t } from '../i18n/messages';

/**
 * Hides a screen the department may not open. This is for clarity only:
 * the server enforces the same matrix and answers 403 whatever the browser does.
 */
export function RequirePermission({ screen, children }: { screen: string; children: ReactNode }) {
  const { me } = useAuth();
  if (me && can(me.permissions, screen)) return <>{children}</>;
  return (
    <section className="cp-denied" role="alert">
      <h1 className="cp-h1">{t('denied.title')}</h1>
      <p>{me ? departmentName(me.department) : ''} · {t('denied.body')}</p>
      <Link className="cp-btn" to="/">{t('denied.home')}</Link>
    </section>
  );
}
