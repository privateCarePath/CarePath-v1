import { Navigate, useNavigate } from 'react-router-dom';
import { AuthFrame, SecondaryButton, Title } from '../../components/auth';
import { T, useI18n } from '../../i18n/I18n';
import { useStaffSession } from '../../state/staffSession';
import { StaffAdmin } from './StaffAdmin';
import { isClinical, usableTypes } from './StaffGate';
import { StaffLayout } from './StaffLayout';

/**
 * Where a staff sign-in lands. Clinical staff (doctor, nurse, reception) go to Patients, also when
 * they are admins too; an admin with no clinical role, or any admin of a clinic still in review,
 * gets the Staff page here; a member with neither keeps this placeholder.
 */
export function StaffHome() {
  const { t } = useI18n();
  const navigate = useNavigate();
  const { session, restoring, signOut, isAdmin, staffTypes, clinicPending } = useStaffSession();

  if (restoring) {
    return (
      <AuthFrame variant="center" busy>
        <p className="auth-p">{t('staff.home.restoring')}</p>
      </AuthFrame>
    );
  }
  if (!session) return <Navigate to="/staff/login" replace />;
  if (isClinical(usableTypes(staffTypes, clinicPending))) return <Navigate to="/staff/patients" replace />;
  if (isAdmin) {
    return (
      <StaffLayout>
        <StaffAdmin />
      </StaffLayout>
    );
  }

  async function leave() {
    await signOut();
    navigate('/staff/login', { replace: true });
  }

  return (
    <AuthFrame variant="center">
      <Title k="staff.home.title" />
      <p className="auth-p">
        {session.user ? (
          <T k="staff.home.bodyNamed" vars={{ facility: session.facility.name, name: session.user.full_name }} />
        ) : (
          <T k="staff.home.body" vars={{ facility: session.facility.name }} />
        )}
      </p>
      <p className="auth-p auth-p--sm">{t('staff.home.next')}</p>
      <SecondaryButton onClick={() => void leave()}>{t('staff.home.signOut')}</SecondaryButton>
    </AuthFrame>
  );
}
