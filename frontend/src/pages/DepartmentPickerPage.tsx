import { useNavigate } from 'react-router-dom';
import { useAuth } from '../auth/AuthContext';
import { departmentName, type Department } from '../config/screens';
import { t } from '../i18n/messages';

const DOES: Record<Department, string> = {
  RECEPTION: 'دخول وخروج المرضى، الأسرّة، والنقل',
  OUTPATIENT: 'المواعيد وقايمة الانتظار والكشف في العيادات',
  DOCTOR: 'مرضاك، المرور، الطلبات، النتايج، والعمليات',
  NURSE: 'الوردية، الجرعات، العلامات الحيوية، والتغذية',
  FINANCE: 'الحسابات، الدفع، الخروج، والتعاقدات',
  PHARMACY: 'طلبات الصرف والمرتجعات والنواقص',
  LAB: 'العينات ورفع النتايج والإجراءات المحجوزة',
  ADMIN: 'المستخدمين، الصلاحيات، الاشتراك، والتقارير',
};

export function DepartmentPickerPage() {
  const { me, switchDepartment } = useAuth();
  const navigate = useNavigate();
  if (!me) return null;

  async function pick(d: Department) {
    if (d !== me!.department) await switchDepartment(d);
    navigate('/', { replace: true });
  }

  return (
    <main className="cp-picker">
      <h1 className="cp-h1">{t('picker.title')}</h1>
      <p className="cp-muted">{t('picker.sub')}</p>
      <div className="cp-cards">
        {me.departments.map((d) => (
          <button key={d} type="button" className="cp-card cp-card-button" onClick={() => void pick(d)}>
            <span className="cp-card-title">{departmentName(d)}</span>
            <span className="cp-muted">{DOES[d]}</span>
            <span className="cp-card-go">{t('picker.enter')}</span>
          </button>
        ))}
      </div>
    </main>
  );
}
