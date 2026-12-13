import { useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import { api } from '../api/client';
import type { Order } from '../api/clinical';
import { useAuth } from '../auth/AuthContext';
import { AdmissionSelector } from '../components/AdmissionSelector';
import { NotesPanel } from '../components/chart/NotesPanel';
import { OrdersPanel } from '../components/chart/OrdersPanel';
import { PrescriptionsPanel } from '../components/chart/PrescriptionsPanel';
import { ResultsPanel } from '../components/chart/ResultsPanel';
import { VitalsPanel } from '../components/chart/VitalsPanel';
import { FluidsPanel } from '../components/chart/FluidsPanel';
import { TabPanel, Tabs } from '../components/Tabs';
import { can } from '../config/screens';
import { formatDateTime } from '../utils/format';

/** The doctor's round: one patient at a time, everything about them in four tabs. Nurses get it read-only. */
export function RoundPage() {
  const { me } = useAuth();
  const [tab, setTab] = useState('notes');
  if (!me) return null;
  const canWrite = can(me.permissions, 'ROUND', 'EDIT');
  const canOrder = can(me.permissions, 'ORDERS', 'EDIT');
  const canSeeOrders = can(me.permissions, 'ORDERS', 'VIEW');
  const canSeeResults = can(me.permissions, 'RESULTS', 'VIEW');
  const tabs = [
    { id: 'notes', label: 'ملاحظات المرور' },
    { id: 'meds', label: 'العلاج' },
    ...(canSeeOrders ? [{ id: 'orders', label: 'الطلبات' }] : []),
    ...(canSeeResults ? [{ id: 'results', label: 'النتايج' }] : []),
    ...(can(me.permissions, 'NURSING_ENTRY', 'VIEW') ? [{ id: 'nursing', label: 'التمريض' }] : []),
  ];
  return (
    <section className="cp-page">
      <h1 className="cp-h1">مرور الطبيب</h1>
      {canWrite && <NewResults />}
      <AdmissionSelector title="اختار المريض">
        {(a) => (
          <>
            <Tabs tabs={tabs} value={tab} onChange={setTab} label="ملف المريض" />
            <TabPanel id={tab}>
              {tab === 'notes' && <NotesPanel admissionId={a.id} canWrite={canWrite} />}
              {tab === 'meds' && <PrescriptionsPanel admissionId={a.id} canWrite={canWrite} />}
              {tab === 'orders' && <OrdersPanel admissionId={a.id} canOrder={canOrder} />}
              {tab === 'results' && <ResultsPanel admissionId={a.id} canAcknowledge={canWrite} />}
              {tab === 'nursing' && (
                <>
                  <h3 className="cp-h3">العلامات الحيوية</h3>
                  <VitalsPanel admissionId={a.id} canWrite={false} />
                  <h3 className="cp-h3">السوائل النهارده</h3>
                  <FluidsPanel admissionId={a.id} canWrite={false} />
                </>
              )}
            </TabPanel>
          </>
        )}
      </AdmissionSelector>
    </section>
  );
}

/** Results approved by the lab that no doctor has confirmed seeing yet. Critical ones first. */
function NewResults() {
  const [items, setItems] = useState<Order[]>([]);
  useEffect(() => {
    api<Order[]>('GET', '/api/v1/results/unacknowledged').then(setItems).catch(() => setItems([]));
  }, []);
  if (items.length === 0) return null;
  return (
    <section className="cp-panel cp-requests" aria-labelledby="newres-h">
      <h2 className="cp-h2" id="newres-h">نتايج جديدة ({items.length})</h2>
      <ul className="cp-list">
        {items.slice(0, 8).map((o) => (
          <li key={o.id} className="cp-list-row">
            <span className="cp-stack-tight">
              <strong>{o.patientName} · {o.service?.nameAr}</strong>
              <span className="cp-muted">سرير <bdi dir="ltr">{o.bedCode}</bdi> · {formatDateTime(o.approvedAt)}</span>
            </span>
            <span className="cp-order-tags">
              {o.critical && <span className="cp-tag is-critical">حرجة</span>}
              <Link className="cp-btn cp-btn-secondary" to={`/rounds?admission=${o.admissionId}`}>افتح</Link>
            </span>
          </li>
        ))}
      </ul>
    </section>
  );
}
