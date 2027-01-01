import { Navigate, Route, Routes } from 'react-router-dom';
import { isMockMode } from './api';
import { AppPlaceholder } from './screens/login/AppPlaceholder';
import { FacilityPicker } from './screens/login/FacilityPicker';
import { Lockout } from './screens/login/Lockout';
import { Login } from './screens/login/Login';
import { RecoveryCode, RecoveryDone, RecoveryPassword, RecoveryRequest } from './screens/recovery/Recovery';
import { SignupBasics } from './screens/signup/SignupBasics';
import { PlatformConsent, SignupPending, SignupVerify, UserCode } from './screens/signup/SignupSteps';
import { ClinicReview } from './screens/platform/ClinicReview';
import { DoctorReview } from './screens/platform/DoctorReview';
import { PlatformDoctors } from './screens/platform/PlatformDoctors';
import { PlatformClinics } from './screens/platform/PlatformClinics';
import { PlatformLayout } from './screens/platform/PlatformLayout';
import { PlatformLogin } from './screens/platform/PlatformLogin';
import { PatientFile } from './screens/patients/PatientFile';
import { PatientsPage } from './screens/patients/PatientsPage';
import { SharedRecordPage } from './screens/patients/SharedRecordPage';
import { VisitPrintPage } from './screens/patients/VisitPrintPage';
import { PortalAccessLog } from './screens/portal/PortalAccessLog';
import { PortalHome } from './screens/portal/PortalHome';
import { PortalLayout } from './screens/portal/PortalLayout';
import { PortalLogin } from './screens/portal/PortalLogin';
import { PortalSetup } from './screens/portal/PortalSetup';
import { PortalShare } from './screens/portal/PortalShare';
import { PortalSharing } from './screens/portal/PortalSharing';
import { PortalVisitPage } from './screens/portal/PortalVisitPage';
import { ReportsPage } from './screens/reports/ReportsPage';
import { AccessLogPage } from './screens/access/AccessLogPage';
import { TodayPage } from './screens/today/TodayPage';
import { AcceptInvite } from './screens/staff/AcceptInvite';
import { ForgotPassword } from './screens/staff/ForgotPassword';
import { MyAccount } from './screens/staff/MyAccount';
import { StaffAdmin } from './screens/staff/StaffAdmin';
import { CLINICAL, StaffGate } from './screens/staff/StaffGate';
import { StaffHome } from './screens/staff/StaffHome';
import { StaffLogin } from './screens/staff/StaffLogin';
import { StaffMemberPage } from './screens/staff/StaffMemberPage';

/**
 * The staff screens talk to the backend as it is today (A2). The Track B screens (identifier
 * login, recovery, signup) implement the proposed contract the backend serves only from B1/B3 on,
 * so a live build leaves them out and opens the staff sign-in; a mock build keeps them, as the
 * design preview they are.
 */
export function AppRoutes({ live = !isMockMode }: { live?: boolean }) {
  return (
    <Routes>
      <Route path="/staff/login" element={<StaffLogin />} />
      <Route path="/staff" element={<StaffHome />} />
      <Route path="/staff/team" element={<StaffGate allow={['ADMIN']}><StaffAdmin /></StaffGate>} />
      <Route path="/staff/team/:personId" element={<StaffGate allow={['ADMIN']}><StaffMemberPage /></StaffGate>} />
      <Route path="/staff/account" element={<StaffGate allow={['ADMIN', ...CLINICAL]}><MyAccount /></StaffGate>} />
      <Route path="/staff/access" element={<StaffGate allow={['ADMIN']}><AccessLogPage /></StaffGate>} />
      <Route path="/staff/reports" element={<StaffGate allow={['ADMIN']}><ReportsPage /></StaffGate>} />
      <Route path="/staff/today" element={<StaffGate allow={CLINICAL}><TodayPage /></StaffGate>} />
      <Route path="/staff/patients" element={<StaffGate allow={CLINICAL}><PatientsPage /></StaffGate>} />
      <Route path="/staff/patients/:id" element={<StaffGate allow={CLINICAL}><PatientFile /></StaffGate>} />
      <Route path="/staff/patients/:id/visits/:visitId/print" element={<StaffGate allow={['DOCTOR']}><VisitPrintPage /></StaffGate>} />
      <Route path="/staff/patients/:id/other-clinics" element={<StaffGate allow={['DOCTOR']}><SharedRecordPage /></StaffGate>} />
      <Route path="/invite" element={<AcceptInvite />} />
      <Route path="/new-password" element={<AcceptInvite purpose="password" />} />
      <Route path="/reset-password" element={<AcceptInvite purpose="reset" />} />
      <Route path="/staff/forgot-password" element={<ForgotPassword />} />

      <Route path="/platform/login" element={<PlatformLogin />} />
      <Route path="/platform" element={<PlatformLayout><PlatformClinics /></PlatformLayout>} />
      <Route path="/platform/doctors" element={<PlatformLayout><PlatformDoctors /></PlatformLayout>} />
      <Route path="/platform/doctors/:id" element={<PlatformLayout><DoctorReview /></PlatformLayout>} />
      <Route path="/platform/clinics/:id" element={<PlatformLayout><ClinicReview /></PlatformLayout>} />

      <Route path="/portal/setup" element={<PortalSetup />} />
      <Route path="/portal/share" element={<PortalShare />} />
      <Route path="/portal/login" element={<PortalLogin />} />
      <Route path="/portal" element={<PortalLayout><PortalHome /></PortalLayout>} />
      <Route path="/portal/access" element={<PortalLayout><PortalAccessLog /></PortalLayout>} />
      <Route path="/portal/sharing" element={<PortalLayout><PortalSharing /></PortalLayout>} />
      <Route path="/portal/visits/:id" element={<PortalLayout><PortalVisitPage /></PortalLayout>} />

      {!live && (
        <>
          <Route path="/login" element={<Login />} />
          <Route path="/login/facility" element={<FacilityPicker />} />
          <Route path="/login/locked" element={<Lockout />} />
          <Route path="/app" element={<AppPlaceholder />} />

          <Route path="/recover" element={<RecoveryRequest />} />
          <Route path="/recover/code" element={<RecoveryCode />} />
          <Route path="/recover/password" element={<RecoveryPassword />} />
          <Route path="/recover/done" element={<RecoveryDone />} />

          <Route path="/signup" element={<SignupBasics />} />
          <Route path="/signup/verify" element={<SignupVerify />} />
          <Route path="/signup/consent" element={<PlatformConsent />} />
          <Route path="/signup/code" element={<UserCode />} />
          <Route path="/signup/pending" element={<SignupPending />} />
        </>
      )}

      <Route path="*" element={<Navigate to={live ? '/staff/login' : '/login'} replace />} />
    </Routes>
  );
}

export function App() {
  return (
    <>
      <AppRoutes />
      {isMockMode && (
        <span className="tag tag-accent-2 auth-mock" dir="ltr">
          MOCK API
        </span>
      )}
    </>
  );
}
