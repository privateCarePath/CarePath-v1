import type { ReactNode } from 'react';
import { Navigate } from 'react-router-dom';
import { AppHeader } from '../../components/admin/AppHeader';
import { IconBuilding } from '../../components/admin/Icons';
import { useI18n } from '../../i18n/I18n';
import { usePlatformSession } from '../../state/platformSession';

/** The platform shell; without a token (a reload, a 401) it opens the sign-in. */
export function PlatformLayout({ children }: { children: ReactNode }) {
  const { t } = useI18n();
  const { signedIn, email, signOut } = usePlatformSession();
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
