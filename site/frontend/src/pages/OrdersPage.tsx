import { useAuth } from '../auth/AuthContext';
import { AdmissionSelector } from '../components/AdmissionSelector';
import { OrdersPanel } from '../components/chart/OrdersPanel';
import { can } from '../config/screens';

export function OrdersPage() {
  const { me } = useAuth();
  if (!me) return null;
  const canOrder = can(me.permissions, 'ORDERS', 'EDIT');
  return (
    <section className="cp-page">
      <h1 className="cp-h1">الطلبات</h1>
      <p className="cp-muted">{canOrder ? 'اختار المريض، وبعدين اطلب التحاليل والأشعة مرة واحدة.' : 'اختار المريض عشان تشوف طلباته وحالتها.'}</p>
      <AdmissionSelector title="اختار المريض">
        {(a) => <OrdersPanel admissionId={a.id} canOrder={canOrder} />}
      </AdmissionSelector>
    </section>
  );
}
