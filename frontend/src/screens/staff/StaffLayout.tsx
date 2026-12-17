import type { ReactNode } from 'react';
import { useNavigate } from 'react-router-dom';
import { AppHeader } from '../../components/admin/AppHeader';
import { IconBadge } from '../../components/admin/Icons';
import { useI18n } from '../../i18n/I18n';
import type { StaffType } from '../../lib/jwt';
import { useStaffSession } from '../../state/staffSession';

const ROLE_ORDER: StaffType[] = ['ADMIN', 'DOCTOR', 'NURSE', 'RECEPTIONIST'];

/** The clinic shell: CarePath and the Staff tab (admins), the person, their role and clinic. */
export function StaffLayout({ children }: { children: ReactNode }) {
  const { t } = useI18n();
  const navigate = useNavigate();
  const { session, staffTypes, isAdmin, displayName, signOut } = useStaffSession();

  const role = ROLE_ORDER.filter((r) => staffTypes.includes(r))
    .map((r) => t(`role.${r}`))
    .join(' · ');
  const detail = [session?.facility.name, role].filter(Boolean).join(' · ');

  return (
    <div className="admin-shell">
      <AppHeader
        nav={isAdmin ? [{ to: '/staff', label: t('staffAdmin.nav'), icon: <IconBadge /> }] : []}
        person={{ name: displayName ?? session?.facility.name ?? '', detail: displayName ? detail : role }}
        onSignOut={() => {
          void signOut().then(() => navigate('/staff/login', { replace: true }));
        }}
      />
      <main className="admin-main">{children}</main>
    </div>
  );
}

export { ROLE_ORDER };
