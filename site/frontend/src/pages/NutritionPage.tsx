import { useCallback, useEffect, useState } from 'react';
import { api, errorText } from '../api/client';
import { DIET_AR, MEAL_AR, type DietType, type Meal, type MealStatus, type PatientMeals, type WardMeals } from '../api/nursing';
import { useAuth } from '../auth/AuthContext';
import { WardPicker } from '../components/WardPicker';
import { can } from '../config/screens';
import { todayCairo } from '../utils/time';

const MEALS: Meal[] = ['BREAKFAST', 'LUNCH', 'DINNER'];
const DIETS = Object.keys(DIET_AR) as DietType[];

/** The ward's meal sheet: each patient's diet and whether each meal was delivered or refused. */
export function NutritionPage() {
  const { me } = useAuth();
  const [ward, setWard] = useState<string | null>(null);
  const [data, setData] = useState<WardMeals | null>(null);
  const [error, setError] = useState('');
  const [editing, setEditing] = useState<string | null>(null);

  const load = useCallback(() => {
    if (!ward) return;
    api<WardMeals>('GET', `/api/v1/wards/${ward}/meals`).then(setData).catch(() => setError('معرفناش نحمّل الوجبات.'));
  }, [ward]);
  useEffect(load, [load]);

  if (!me) return null;
  const canEdit = can(me.permissions, 'NUTRITION', 'EDIT');

  async function meal(p: PatientMeals, m: Meal, status: MealStatus) {
    setError('');
    try {
      await api('POST', `/api/v1/admissions/${p.admissionId}/meals`, { date: data?.date ?? todayCairo(), meal: m, status });
      load();
    } catch (err) {
      setError(errorText(err, 'معرفناش نسجّل الوجبة.'));
    }
  }

  const counts = data ? DIETS.map((d) => [d, data.patients.filter((p) => (p.diet?.dietType ?? 'REGULAR') === d).length] as const).filter(([, n]) => n > 0) : [];
  return (
    <section className="cp-page">
      <h1 className="cp-h1">التغذية</h1>
      <WardPicker value={ward} onChange={(id) => { setWard(id); setData(null); setEditing(null); }} />
      {data && counts.length > 0 && (
        <ul className="cp-counts" aria-label="ملخص للمطبخ">
          {counts.map(([d, n]) => <li key={d} className={'cp-count' + (d === 'NPO' ? ' is-overdue' : '')}><strong>{n}</strong> {DIET_AR[d]}</li>)}
        </ul>
      )}
      <div aria-live="polite">{error && <p className="cp-alert" role="alert">{error}</p>}</div>
      {data?.patients.length === 0 && <p className="cp-muted">مفيش مرضى في القسم ده.</p>}
      {data && data.patients.length > 0 && (
        <div className="cp-scroll">
          <table className="cp-table cp-meals">
            <caption className="cp-sr">وجبات {data.date}</caption>
            <thead><tr><th scope="col">المريض</th><th scope="col">النظام الغذائي</th>{MEALS.map((m) => <th key={m} scope="col">{MEAL_AR[m]}</th>)}</tr></thead>
            <tbody>
              {data.patients.map((p) => {
                const diet = p.diet?.dietType ?? 'REGULAR';
                return (
                  <tr key={p.admissionId} className={diet === 'NPO' ? 'is-npo' : undefined}>
                    <th scope="row"><span className="cp-stack-tight"><span>سرير <bdi dir="ltr">{p.bedCode}</bdi></span><strong>{p.patientName}</strong></span></th>
                    <td>
                      {editing === p.admissionId
                        ? <DietForm admissionId={p.admissionId} current={diet} onDone={() => { setEditing(null); load(); }} onCancel={() => setEditing(null)} onError={setError} />
                        : (
                          <span className="cp-stack-tight">
                            <strong>{DIET_AR[diet]}</strong>
                            {p.diet?.note && <span className="cp-muted">{p.diet.note}</span>}
                            {!p.diet && <span className="cp-muted">مفيش أمر غذائي</span>}
                            {canEdit && <button type="button" className="cp-link" onClick={() => setEditing(p.admissionId)}>تغيير</button>}
                          </span>
                        )}
                    </td>
                    {MEALS.map((m) => {
                      const r = p.meals[m];
                      return (
                        <td key={m}>
                          {diet === 'NPO' && !r ? <span className="cp-tag is-critical">صايم</span>
                            : r ? <span className={'cp-tag' + (r.status === 'REFUSED' ? ' is-critical' : ' is-new')}>{r.status === 'DELIVERED' ? 'اتسلمت' : 'رفض'}</span>
                              : canEdit ? (
                                <span className="cp-order-tags">
                                  <button type="button" className="cp-btn cp-btn-secondary" onClick={() => void meal(p, m, 'DELIVERED')}>اتسلمت</button>
                                  <button type="button" className="cp-link" onClick={() => void meal(p, m, 'REFUSED')}>رفض</button>
                                </span>
                              ) : <span className="cp-muted">–</span>}
                        </td>
                      );
                    })}
                  </tr>
                );
              })}
            </tbody>
          </table>
        </div>
      )}
    </section>
  );
}

function DietForm({ admissionId, current, onDone, onCancel, onError }: {
  admissionId: string; current: DietType; onDone: () => void; onCancel: () => void; onError: (m: string) => void;
}) {
  const [type, setType] = useState<DietType>(current);
  const [note, setNote] = useState('');
  async function save() {
    try {
      await api('POST', `/api/v1/admissions/${admissionId}/diet`, { dietType: type, note: note.trim() || null });
      onDone();
    } catch (err) {
      onError(errorText(err, 'معرفناش نغيّر النظام الغذائي.'));
    }
  }
  return (
    <span className="cp-stack-tight" role="group" aria-label="تغيير النظام الغذائي">
      <label htmlFor={'diet-' + admissionId} className="cp-sr">النظام الغذائي</label>
      <select id={'diet-' + admissionId} className="cp-input" value={type} onChange={(e) => setType(e.target.value as DietType)}>
        {DIETS.map((d) => <option key={d} value={d}>{DIET_AR[d]}</option>)}
      </select>
      <label htmlFor={'dietn-' + admissionId} className="cp-sr">ملاحظة</label>
      <input id={'dietn-' + admissionId} className="cp-input" placeholder="ملاحظة (اختياري)" value={note} onChange={(e) => setNote(e.target.value)} maxLength={300} />
      <span className="cp-order-tags">
        <button type="button" className="cp-btn" onClick={() => void save()}>حفظ</button>
        <button type="button" className="cp-link" onClick={onCancel}>رجوع</button>
      </span>
    </span>
  );
}
