import type { ReactNode } from 'react';
import { useNavigate } from 'react-router-dom';
import { AppHeader } from '../../components/admin/AppHeader';
import type { NavItem } from '../../components/admin/AppHeader';
import { IconBadge, IconPatients } from '../../components/admin/Icons';
import { useI18n } from '../../i18n/I18n';
import type { StaffType } from '../../lib/jwt';
import { useStaffSession } from '../../state/staffSession';

const ROLE_ORDER: StaffType[] = ['ADMIN', 'DOCTOR', 'NURSE', 'RECEPTIONIST'];

/**
 * The clinic shell: CarePath, the Patients tab (clinical staff) and the Staff tab (admins), the
 * person, their role and clinic. An admin who is also clinical lands on Patients, so their Staff
 * tab lives at /staff/team; an admin-only member keeps it at /staff.
 */
export function StaffLayout({ children }: { children: ReactNode }) {
  const { t } = useI18n();
  const navigate = useNavigate();
  const { session, staffTypes, isAdmin, displayName, signOut } = useStaffSession();
  const clinical = staffTypes.some((r) => r !== 'ADMIN');
  const nav: NavItem[] = [
    ...(clinical ? [{ to: '/staff/patients', label: t('patients.nav'), icon: <IconPatients /> }] : []),
    ...(isAdmin ? [{ to: clinical ? '/staff/team' : '/staff', label: t('staffAdmin.nav'), icon: <IconBadge />, end: true }] : []),
  ];

  const role = ROLE_ORDER.filter((r) => staffTypes.includes(r))
    .map((r) => t(`role.${r}`))
    .join(' · ');
  const detail = [session?.facility.name, role].filter(Boolean).join(' · ');

  return (
    <div className="admin-shell">
      <AppHeader
        nav={nav}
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
