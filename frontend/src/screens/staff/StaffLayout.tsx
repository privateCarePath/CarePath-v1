import { useEffect, useRef, type ReactNode } from 'react';
import { Link, useLocation, useNavigate } from 'react-router-dom';
import { AppHeader } from '../../components/admin/AppHeader';
import type { NavItem } from '../../components/admin/AppHeader';
import { IconBadge, IconEye, IconFlag, IconPatients, IconShieldCheck } from '../../components/admin/Icons';
import { useI18n } from '../../i18n/I18n';
import { formatDate } from '../../lib/dates';
import type { StaffType } from '../../lib/jwt';
import { useStaffSession } from '../../state/staffSession';
import { usableTypes } from './StaffGate';

const ROLE_ORDER: StaffType[] = ['ADMIN', 'DOCTOR', 'NURSE', 'RECEPTIONIST'];

/**
 * The clinic shell: CarePath, the Patients tab (clinical staff), the Reports, Access log and Staff
 * tabs (admins), the person, their role and clinic. Each page change reads again how many reports
 * wait. While the clinic waits for
 * review, a banner says so and only the Staff tab shows; each page change re-reads the status.
 * A strip asks whoever hasn't confirmed their email to do it once.
 */
export function StaffLayout({ children }: { children: ReactNode }) {
  const { t, locale } = useI18n();
  const navigate = useNavigate();
  const { session, staffTypes, isAdmin, displayName, signOut, clinicStatus, clinicPending, refreshClinicStatus,
    openReports, refreshOpenReports, emailToConfirm } = useStaffSession();
  const { key } = useLocation();
  const firstKey = useRef(key);

  // While the clinic waits for review, each page change asks again (the status was just read at
  // sign-in, so the first page does not), so verification shows on the owner's next click.
  useEffect(() => {
    if (!clinicPending || key === firstKey.current) return;
    void refreshClinicStatus();
  }, [key, clinicPending, refreshClinicStatus]);

  /** Reports and the access log: an administrator's, once the clinic is verified. */
  const oversight = isAdmin && !clinicPending;
  useEffect(() => {
    if (oversight) void refreshOpenReports();
  }, [key, oversight, refreshOpenReports]);

  const clinical = usableTypes(staffTypes, clinicPending).some((r) => r !== 'ADMIN');
  const nav: NavItem[] = [
    ...(clinical ? [{ to: '/staff/patients', label: t('patients.nav'), icon: <IconPatients /> }] : []),
    ...(oversight
      ? [
          {
            to: '/staff/reports',
            label: t('reports.nav'),
            icon: <IconFlag />,
            count: openReports ?? undefined,
            countLabel: t('reports.navCount', { n: openReports ?? 0 }),
          },
          { to: '/staff/access', label: t('accessLog.nav'), icon: <IconEye /> },
        ]
      : []),
    ...(isAdmin ? [{ to: '/staff/team', label: t('staffAdmin.nav'), icon: <IconBadge /> }] : []),
  ];

  const role = ROLE_ORDER.filter((r) => staffTypes.includes(r))
    .map((r) => t(`role.${r}`))
    .join(' · ');
  const detail = [session?.facility.name, role].filter(Boolean).join(' · ');

  return (
    <div className="admin-shell staff-shell">
      <AppHeader
        nav={nav}
        person={{ name: displayName ?? session?.facility.name ?? '', detail: displayName ? detail : role, to: '/staff/account' }}
        onSignOut={() => {
          void signOut().then(() => navigate('/staff/login', { replace: true }));
        }}
      />
      <main className="admin-main">
        {clinicPending && clinicStatus && (
          <div className="notice notice-accent staff-banner" role="status">
            <IconShieldCheck />
            <p>{t('staff.pending.banner', { date: formatDate(clinicStatus.since, locale) })}</p>
          </div>
        )}
        {emailToConfirm && (
          <div className="notice notice-accent staff-banner">
            <p>
              {t('staff.email.strip')} <Link to="/staff/account">{t('staff.email.stripLink')}</Link>
            </p>
          </div>
        )}
        {children}
      </main>
    </div>
  );
}

export { ROLE_ORDER };
