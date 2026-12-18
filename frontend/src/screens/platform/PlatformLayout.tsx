import { useEffect, type ReactNode } from 'react';
import { Navigate } from 'react-router-dom';
import { AppHeader } from '../../components/admin/AppHeader';
import { IconBuilding } from '../../components/admin/Icons';
import { Skeleton } from '../../components/admin/StateViews';
import { useI18n } from '../../i18n/I18n';
import { usePlatformSession } from '../../state/platformSession';

/**
 * The platform shell. After a reload it first tries the refresh cookie (a loading state meanwhile);
 * with no session (no cookie, expired, a 401 a refresh could not fix) it opens the sign-in.
 */
export function PlatformLayout({ children }: { children: ReactNode }) {
  const { t } = useI18n();
  const { signedIn, email, signOut, restoring, restore } = usePlatformSession();
  useEffect(restore, [restore]);
  if (restoring) {
    return (
      <main className="admin-main">
        <Skeleton rows={3} />
      </main>
    );
  }
  if (!signedIn) return <Navigate to="/platform/login" replace />;
  return (
    <div className="admin-shell">
      <AppHeader
        brandSub={t('platform.brandSub')}
        nav={[{ to: '/platform', label: t('platform.nav.clinics'), icon: <IconBuilding /> }]}
        person={email ? { name: email, detail: t('platform.person.detail') } : { name: t('platform.person.detail'), detail: '' }}
        onSignOut={signOut}
      />
      <main className="admin-main">{children}</main>
    </div>
  );
}
