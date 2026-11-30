import { Navigate, Route, Routes } from 'react-router-dom';
import { isMockMode } from './api';
import { AppPlaceholder } from './screens/login/AppPlaceholder';
import { FacilityPicker } from './screens/login/FacilityPicker';
import { Lockout } from './screens/login/Lockout';
import { Login } from './screens/login/Login';
import { RecoveryCode, RecoveryDone, RecoveryPassword, RecoveryRequest } from './screens/recovery/Recovery';
import { SignupBasics } from './screens/signup/SignupBasics';
import { PlatformConsent, SignupPending, SignupVerify, UserCode } from './screens/signup/SignupSteps';

export function AppRoutes() {
  return (
    <Routes>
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

      <Route path="*" element={<Navigate to="/login" replace />} />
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
