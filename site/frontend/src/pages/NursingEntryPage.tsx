import { useState } from 'react';
import { useAuth } from '../auth/AuthContext';
import { AdmissionSelector } from '../components/AdmissionSelector';
import { FluidsPanel } from '../components/chart/FluidsPanel';
import { NursingNotesPanel } from '../components/chart/NursingNotesPanel';
import { VitalsPanel } from '../components/chart/VitalsPanel';
import { TabPanel, Tabs } from '../components/Tabs';
import { can } from '../config/screens';

export function NursingEntryPage() {
  const { me } = useAuth();
  const [tab, setTab] = useState('vitals');
  if (!me) return null;
  const canWrite = can(me.permissions, 'NURSING_ENTRY', 'EDIT');
  return (
    <section className="cp-page">
      <h1 className="cp-h1">تسجيل التمريض</h1>
      <AdmissionSelector title="اختار المريض">
        {(a) => (
          <>
            <Tabs label="تسجيل التمريض" value={tab} onChange={setTab}
              tabs={[{ id: 'vitals', label: 'العلامات الحيوية' }, { id: 'fluids', label: 'السوائل' }, { id: 'notes', label: 'ملاحظات التمريض' }]} />
            <TabPanel id={tab}>
              {tab === 'vitals' && <VitalsPanel admissionId={a.id} canWrite={canWrite} />}
              {tab === 'fluids' && <FluidsPanel admissionId={a.id} canWrite={canWrite} />}
              {tab === 'notes' && <NursingNotesPanel admissionId={a.id} canWrite={canWrite} />}
            </TabPanel>
          </>
        )}
      </AdmissionSelector>
    </section>
  );
}
