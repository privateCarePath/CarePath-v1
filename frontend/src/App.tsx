import { Navigate, Route, Routes } from 'react-router-dom';
import { useAuth } from './auth/AuthContext';
import { AppShell } from './app/AppShell';
import { RequirePermission } from './app/RequirePermission';
import { SCREENS } from './config/screens';
import { LoginPage } from './pages/LoginPage';
import { SetupPasswordPage } from './pages/SetupPasswordPage';
import { UsersPage } from './pages/UsersPage';
import { DepartmentPickerPage } from './pages/DepartmentPickerPage';
import { HomePage } from './pages/HomePage';
import { BedBoardPage } from './pages/BedBoardPage';
import { ComingSoonPage } from './pages/ComingSoonPage';
import { AdmitPage } from './pages/AdmitPage';
import { TransfersPage } from './pages/TransfersPage';
import { AdmissionRequestPage } from './pages/AdmissionRequestPage';
import { RoundPage } from './pages/RoundPage';
import { OrdersPage } from './pages/OrdersPage';
import { ResultsPage } from './pages/ResultsPage';
import { NursingShiftPage } from './pages/NursingShiftPage';
import { NursingEntryPage } from './pages/NursingEntryPage';
import { NutritionPage } from './pages/NutritionPage';
import { AccountsPage } from './pages/AccountsPage';
import { PaymentsPage } from './pages/PaymentsPage';
import { DischargePage } from './pages/DischargePage';
import { InvoicePrintPage } from './pages/InvoicePrintPage';
import { PriceListsPage } from './pages/PriceListsPage';
import { OperationsPage } from './pages/OperationsPage';
import { PharmacyPage } from './pages/PharmacyPage';
import { ContractsPage } from './pages/ContractsPage';
import type { ReactNode } from 'react';

// Screens built so far; the rest show their milestone.
const BUILT: Record<string, () => ReactNode> = {
  BEDS: () => <BedBoardPage />,
  ADT: () => <AdmitPage />,
  TRANSFER: () => <TransfersPage />,
  ADMISSION_REQUEST: () => <AdmissionRequestPage />,
  ROUND: () => <RoundPage />,
  ORDERS: () => <OrdersPage />,
  RESULTS: () => <ResultsPage />,
  NURSING: () => <NursingShiftPage />,
  NURSING_ENTRY: () => <NursingEntryPage />,
  NUTRITION: () => <NutritionPage />,
  ACCOUNT: () => <AccountsPage />,
  PAYMENTS: () => <PaymentsPage />,
  DISCHARGE: () => <DischargePage />,
  PRICE_LISTS: () => <PriceListsPage />,
  OPERATIONS: () => <OperationsPage />,
  USERS: () => <UsersPage />,
  PHARMACY: () => <PharmacyPage />,
  CONTRACTS: () => <ContractsPage />,
};
import { t } from './i18n/messages';

export function App() {
  const { me, loading } = useAuth();
  if (loading) {
    return <p className="cp-loading" role="status">{t('loading')}</p>;
  }
  if (!me) {
    return (
      <Routes>
        <Route path="/login" element={<LoginPage />} />
        <Route path="/setup-password" element={<SetupPasswordPage />} />
        <Route path="*" element={<Navigate to="/login" replace />} />
      </Routes>
    );
  }
  return (
    <Routes>
      {/* Just signed in: staff with more than one department choose where they work today. */}
      <Route path="/login" element={<Navigate to={me.departments.length > 1 ? '/departments' : '/'} replace />} />
      <Route path="/departments" element={<DepartmentPickerPage />} />
      <Route path="/setup-password" element={<SetupPasswordPage />} />
      <Route element={<AppShell />}>
        <Route index element={<HomePage />} />
        <Route path="/accounts/print" element={<RequirePermission screen="ACCOUNT"><InvoicePrintPage /></RequirePermission>} />
        {SCREENS.filter((s) => s.code !== 'HOME').map((s) => (
          <Route
            key={s.code}
            path={s.path}
            element={
              <RequirePermission screen={s.code}>
                {BUILT[s.code] ? BUILT[s.code]() : <ComingSoonPage screen={s} />}
              </RequirePermission>
            }
          />
        ))}
      </Route>
      <Route path="*" element={<Navigate to="/" replace />} />
    </Routes>
  );
}
