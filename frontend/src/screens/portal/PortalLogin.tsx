import { useEffect } from 'react';
import { Navigate } from 'react-router-dom';
import { Skeleton } from '../../components/admin/StateViews';
import { useI18n } from '../../i18n/I18n';
import { usePortalSession } from '../../state/portalSession';
import { PortalSignIn } from './PortalSignIn';

/** Patient sign-in. */
export function PortalLogin() {
  const { t } = useI18n();
  const { signedIn, restoring, restore } = usePortalSession();

  useEffect(restore, [restore]);

  if (signedIn) return <Navigate to="/portal" replace />;
  if (restoring) {
    return (
      <main className="admin-main">
        <Skeleton rows={2} />
      </main>
    );
  }
  return <PortalSignIn title="portal.login.title" intro={t('portal.login.intro')} />;
}
