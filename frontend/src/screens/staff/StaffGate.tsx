import type { ReactNode } from 'react';
import { Navigate } from 'react-router-dom';
import { AuthFrame } from '../../components/auth';
import { useI18n } from '../../i18n/I18n';
import type { StaffType } from '../../lib/jwt';
import { useStaffSession } from '../../state/staffSession';
import { StaffLayout } from './StaffLayout';

export const CLINICAL: StaffType[] = ['DOCTOR', 'NURSE', 'RECEPTIONIST'];

export function isClinical(staffTypes: StaffType[]): boolean {
  return staffTypes.some((t) => CLINICAL.includes(t));
}

/**
 * The roles the clinic lets this person use right now. While it waits for review only ADMIN
 * counts: the Team page is open, clinical pages are not (the backend refuses them too).
 */
export function usableTypes(staffTypes: StaffType[], clinicPending: boolean): StaffType[] {
  return clinicPending ? staffTypes.filter((t) => t === 'ADMIN') : staffTypes;
}

/**
 * A page in the clinic shell for staff who hold one of `allow`. Waits for a reload's session
 * restore; sends the signed-out to sign-in and anyone else (a clinic still in review counts as
 * non-clinical) to the staff landing. The backend
 * checks every request on its own: this only decides which screen to show.
 */
export function StaffGate({ allow, children }: { allow: StaffType[]; children: ReactNode }) {
  const { t } = useI18n();
  const { session, restoring, staffTypes, clinicPending } = useStaffSession();
  if (restoring) {
    return (
      <AuthFrame variant="center" busy>
        <p className="auth-p">{t('staff.home.restoring')}</p>
      </AuthFrame>
    );
  }
  if (!session) return <Navigate to="/staff/login" replace />;
  if (!usableTypes(staffTypes, clinicPending).some((s) => allow.includes(s))) return <Navigate to="/staff" replace />;
  return <StaffLayout>{children}</StaffLayout>;
}
