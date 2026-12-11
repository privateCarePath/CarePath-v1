import { useEffect, useState, type ReactNode } from 'react';
import { useSearchParams } from 'react-router-dom';
import { api } from '../api/client';
import type { Admission, AdmissionDetail } from '../api/types';
import { InpatientList } from './InpatientList';
import { PatientHeader } from './PatientHeader';

/** Pick an inpatient (or open one from ?admission=), then render the chart for them. */
export function AdmissionSelector({ title, children }: { title: string; children: (a: Admission) => ReactNode }) {
  const [params, setParams] = useSearchParams();
  const [selected, setSelected] = useState<Admission | null>(null);
  const [filter, setFilter] = useState('');
  const fromUrl = params.get('admission');

  useEffect(() => {
    if (fromUrl && fromUrl !== selected?.id) {
      api<AdmissionDetail>('GET', '/api/v1/admissions/' + fromUrl).then((d) => setSelected(d.admission)).catch(() => setSelected(null));
    }
    if (!fromUrl) setSelected(null);
  }, [fromUrl, selected?.id]);

  function choose(a: Admission) {
    setSelected(a);
    setParams({ admission: a.id });
  }

  if (selected) {
    return (
      <>
        <PatientHeader admission={selected} onChange={() => setParams({})} />
        {children(selected)}
      </>
    );
  }
  return (
    <>
      <label htmlFor="adm-filter" className="cp-label">{title}</label>
      <input id="adm-filter" className="cp-input" value={filter} onChange={(e) => setFilter(e.target.value)} placeholder="الاسم أو رقم الملف أو رقم السرير" />
      <InpatientList filter={filter} onSelect={choose} />
    </>
  );
}
