import { useEffect, type ReactNode } from 'react';
import { Navigate, useLocation } from 'react-router-dom';
import { AppHeader } from '../../components/admin/AppHeader';
import { IconBuilding, IconEye, IconLink } from '../../components/admin/Icons';
import { Skeleton } from '../../components/admin/StateViews';
import { useI18n } from '../../i18n/I18n';
import { usePortalSession } from '../../state/portalSession';

/** The patient's shell. After a reload it tries the refresh cookie first; with no session it opens the sign-in. */
export function PortalLayout({ children }: { children: ReactNode }) {
  const { t } = useI18n();
  const { signedIn, profile, signOut, restoring, restore, loadProfile } = usePortalSession();
  const home = useLocation().pathname === '/portal';
  useEffect(restore, [restore]);
  // The home reads the profile itself and says when it can't. After a reload on another page the bar needs it too:
  // the patient's name, and whether their record can be shared.
  useEffect(() => {
    if (signedIn && !profile && !home) loadProfile().catch(() => undefined);
  }, [signedIn, profile === null, home, loadProfile]);
  if (restoring) {
    return (
      <main className="admin-main">
        <Skeleton rows={2} />
      </main>
    );
  }
  if (!signedIn) return <Navigate to="/portal/login" replace />;
  return (
    <div className="admin-shell">
      <AppHeader
        brandSub={t('portal.brandSub')}
        wrap
        nav={[
          { to: '/portal', label: t('portal.nav.home'), icon: <IconBuilding />, end: true },
          { to: '/portal/access', label: t('portal.access.title'), icon: <IconEye /> },
          ...(profile?.recordSharing ? [{ to: '/portal/sharing', label: t('portal.sharing.title'), icon: <IconLink /> }] : []),
        ]}
        person={profile ? { name: profile.fullName ?? profile.email, detail: profile.fullName ? profile.email : '' } : null}
        onSignOut={signOut}
      />
      <main className="admin-main">{children}</main>
    </div>
  );
}
