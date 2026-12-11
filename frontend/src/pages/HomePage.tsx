import { Link } from 'react-router-dom';
import { useAuth } from '../auth/AuthContext';
import { can, departmentName, SCREENS } from '../config/screens';
import { t } from '../i18n/messages';

// Quick actions per department. Task counts come from GET /api/v1/me/home in M1; the shortcuts already respect permissions.
const QUICK: Record<string, string[]> = {
  RECEPTION: ['ADT', 'DISCHARGE', 'PAYMENTS'],
  DOCTOR: ['ROUND', 'ORDERS', 'ADMISSION_REQUEST'],
  NURSE: ['NURSING', 'NURSING_ENTRY', 'NUTRITION'],
  FINANCE: ['PAYMENTS', 'CONTRACTS', 'PRICE_LISTS'],
  PHARMACY: ['PHARMACY'],
  LAB: ['RESULTS'],
  ADMIN: ['USERS', 'REPORTS', 'SYSTEM_STATUS'],
  OUTPATIENT: ['ADMISSION_REQUEST'],
};

export function HomePage() {
  const { me } = useAuth();
  if (!me) return null;
  const quick = (QUICK[me.department] ?? [])
    .filter((code) => can(me.permissions, code))
    .map((code) => SCREENS.find((s) => s.code === code)!)
    .filter(Boolean);
  return (
    <section className="cp-page">
      <h1 className="cp-h1">{t('home.hello')} · {departmentName(me.department)}</h1>
      <p className="cp-muted">{t('home.sub')}</p>
      <h2 className="cp-h2">{t('home.quick')}</h2>
      <div className="cp-actions">
        {quick.map((s) => (
          <Link key={s.code} to={s.path} className="cp-btn cp-btn-lg">{s.nameAr}</Link>
        ))}
      </div>
    </section>
  );
}
