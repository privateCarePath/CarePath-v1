import { useEffect, useRef, type ReactNode } from 'react';
import { Link, useLocation, useNavigate } from 'react-router-dom';
import type { LicenceStatus } from '../../api/licence';
import { AppHeader } from '../../components/admin/AppHeader';
import type { NavItem } from '../../components/admin/AppHeader';
import { IconBadge, IconCalendar, IconEye, IconFlag, IconPatients, IconShieldCheck } from '../../components/admin/Icons';
import { useI18n } from '../../i18n/I18n';
import type { MessageKey } from '../../i18n/messages';
import { formatDate } from '../../lib/dates';
import type { StaffType } from '../../lib/jwt';
import { useStaffSession } from '../../state/staffSession';
import { usableTypes } from './StaffGate';


const LICENCE_STRIP: Record<Exclude<LicenceStatus, 'VERIFIED'>, MessageKey> = {
  NOT_SENT: 'staff.licence.notSent',
  PENDING: 'staff.licence.waiting',
  REJECTED: 'staff.licence.refused',
  WITHDRAWN: 'staff.licence.refused',
};

const ROLE_ORDER: StaffType[] = ['ADMIN', 'DOCTOR', 'NURSE', 'RECEPTIONIST'];

/**
 * The clinic shell: CarePath, the Today and Patients tabs (clinical staff), the Reports, Access log and Staff
 * tabs (admins), the person, their role and clinic. Each page change reads again how many reports
 * wait. While the clinic waits for
 * review, a banner says so and only the Staff tab shows; each page change re-reads the status.
 * A strip tells a doctor that their licence isn't verified, and each page change asks again until it is.
 * Another asks whoever hasn't confirmed their email to do it once.
 */
export function StaffLayout({ children }: { children: ReactNode }) {
  const { t, locale } = useI18n();
  const navigate = useNavigate();
  const { session, staffTypes, isAdmin, displayName, signOut, clinicStatus, clinicPending, refreshClinicStatus,
    openReports, refreshOpenReports, emailToConfirm, licence, refreshLicence } = useStaffSession();
  const { key } = useLocation();
  const firstKey = useRef(key);

  // While the clinic waits for review, each page change asks again (the status was just read at
  // sign-in, so the first page does not), so verification shows on the owner's next click.
  useEffect(() => {
    if (!clinicPending || key === firstKey.current) return;
    void refreshClinicStatus();
  }, [key, clinicPending, refreshClinicStatus]);

  // Also after a failed read: nobody knows then, and the server still decides.
  const unchecked = staffTypes.includes('DOCTOR') && licence !== 'VERIFIED';
  useEffect(() => {
    if (!unchecked || key === firstKey.current) return;
    void refreshLicence();
  }, [key, unchecked, refreshLicence]);

  /** Reports and the access log: an administrator's, once the clinic is verified. */
  const oversight = isAdmin && !clinicPending;
  useEffect(() => {
    if (oversight) void refreshOpenReports();
  }, [key, oversight, refreshOpenReports]);

  const clinical = usableTypes(staffTypes, clinicPending).some((r) => r !== 'ADMIN');
  const nav: NavItem[] = [
    ...(clinical
      ? [
          { to: '/staff/today', label: t('today.nav'), icon: <IconCalendar /> },
          { to: '/staff/patients', label: t('patients.nav'), icon: <IconPatients /> },
        ]
      : []),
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
        {licence !== null && licence !== 'VERIFIED' && (
          <div className="notice notice-warn staff-banner">
            <p>
              {t(LICENCE_STRIP[licence])} <Link to="/staff/account">{t('staff.licence.link')}</Link>
            </p>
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
