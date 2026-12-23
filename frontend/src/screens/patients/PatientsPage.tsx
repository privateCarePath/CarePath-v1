import { useId, useState, type FormEvent } from 'react';
import { Link } from 'react-router-dom';
import { patientsApi, type Gender, type PatientSummary, type SearchResult } from '../../api/patients';
import { DataTable, type Column } from '../../components/admin/DataTable';
import { IconPlus, IconSearch } from '../../components/admin/Icons';
import { PageHead } from '../../components/admin/PageHead';
import { Empty } from '../../components/admin/StateViews';
import { useI18n } from '../../i18n/I18n';
import type { MessageKey } from '../../i18n/messages';
import { codeOf, genericErrorKey } from '../../lib/apiErrors';
import { holdsLongNumber, normalizeDigitsField, normalizePhone } from '../../lib/normalize';
import { useStaffSession } from '../../state/staffSession';
import { NewPatientDialog } from './NewPatientDialog';
import { NoIdDialog } from './NoIdDialog';
import { PatientName } from './PatientName';
import { MOBILE, sexKey, useAuthLost } from './shared';
import { WaitingList } from './WaitingList';

/**
 * Find a patient. One box takes a national ID (14 digits: an exact lookup, the number sent in a
 * POST body), a file number (shorter digits) or a name, which needs a second detail. Results are
 * always a list, never opened for you, and show the mobile's last four digits only. The files still
 * waiting for an ID sit under the results; doctors and nurses can open such a file.
 */
export function PatientsPage() {
  const { t } = useI18n();
  const { staffTypes } = useStaffSession();
  const canOpenWithoutId = staffTypes.includes('DOCTOR') || staffTypes.includes('NURSE');
  const onAuthLost = useAuthLost();
  const ids = { query: useId(), phone: useId(), birth: useId(), gender: useId() };
  const [query, setQuery] = useState('');
  const [phone, setPhone] = useState('');
  const [birthDate, setBirthDate] = useState('');
  const [gender, setGender] = useState<'' | Gender>('');
  const [result, setResult] = useState<SearchResult | null>(null);
  const [problem, setProblem] = useState<MessageKey | null>(null);
  const [busy, setBusy] = useState(false);
  const [noId, setNoId] = useState(false);
  const [newPatient, setNewPatient] = useState<{ name: string; phone: string } | null>(null);

  async function run(find: () => Promise<SearchResult>) {
    setBusy(true);
    try {
      setResult(await find());
    } catch (err) {
      if (onAuthLost(err)) return;
      const code = codeOf(err);
      if (code === 'PATIENT_NOT_FOUND') setResult({ items: [], truncated: false });
      else if (code === 'NATIONAL_ID_INVALID') setProblem('patients.search.idInvalid');
      else if (code === 'PATIENT_LOOKUP_RATE_LIMITED' || code === 'RATE_LIMITED') setProblem('patients.search.rateLimited');
      else if (code === 'INVALID_PATIENT_SEARCH') setProblem('patients.search.needDetail');
      else setProblem(genericErrorKey(err));
    } finally {
      setBusy(false);
    }
  }

  async function submit(e: FormEvent) {
    e.preventDefault();
    if (busy) return;
    setProblem(null);
    setResult(null);
    const q = query.trim();
    const digits = normalizeDigitsField(q);
    if (!q) return setProblem('patients.search.needQuery');
    if (/^\d{14}$/.test(digits)) {
      return run(async () => ({ items: [await patientsApi.lookup(digits)], truncated: false }));
    }
    if (/^\d+$/.test(digits)) {
      if (digits.length > 9) return setProblem('patients.search.idInvalid');
      return run(() => patientsApi.search({ fileNo: Number(digits) }));
    }
    // A national ID goes only in a request body (review #7, findings F3 and B6).
    if (holdsLongNumber(q)) return setProblem('patients.search.numberInName');
    const mobile = normalizePhone(phone);
    if (!mobile && !birthDate && !gender) return setProblem('patients.search.needDetail');
    if (mobile && !MOBILE.test(mobile)) return setProblem('patients.search.phoneInvalid');
    return run(() =>
      patientsApi.search({ q, phone: mobile || undefined, birthDate: birthDate || undefined, gender: gender || undefined }),
    );
  }

  function registerFromSearch() {
    const typed = query.trim();
    setNewPatient({ name: /^\d+$/.test(normalizeDigitsField(typed)) ? '' : typed, phone: normalizePhone(phone) });
  }

  const columns: Column<PatientSummary>[] = [
    {
      key: 'name',
      label: t('patients.col.name'),
      className: 'col-strong',
      render: (p) => (
        <span>
          <Link className="row-link" to={`/staff/patients/${p.id}`}>
            <PatientName name={p.fullName} />
          </Link>
          {p.identifierType === 'NONE' && <span className="tag tag-neutral name-tag">{t('patients.noId.tag')}</span>}
        </span>
      ),
    },
    { key: 'file', label: t('patients.col.fileNo'), render: (p) => <bdi dir="ltr">{p.fileNo}</bdi> },
    { key: 'age', label: t('patients.col.age'), render: (p) => (p.age === null ? '—' : t('patients.age', { age: String(p.age) })) },
    {
      key: 'sex',
      label: t('patients.col.sex'),
      render: (p) => {
        const k = sexKey(p.gender);
        return k ? t(k) : '—';
      },
    },
    {
      key: 'mobile',
      label: t('patients.col.mobile'),
      className: 'col-muted',
      render: (p) => (p.phoneLast4 ? <bdi dir="ltr">{`•••• ${p.phoneLast4}`}</bdi> : '—'),
    },
  ];

  return (
    <>
      <PageHead
        title={t('patients.title')}
        intro={t('patients.intro')}
        action={
          <>
            {canOpenWithoutId && (
              <button type="button" className="btn btn-secondary" onClick={() => setNoId(true)}>
                {t('patients.noId.open')}
              </button>
            )}
            <button type="button" className="btn btn-primary" onClick={() => setNewPatient({ name: '', phone: '' })}>
              <IconPlus />
              <span>{t('patients.new')}</span>
            </button>
          </>
        }
      />

      <form className="patient-search" role="search" aria-label={t('patients.search.label')} onSubmit={submit} noValidate>
        <div className="field patient-search-query">
          <label className="field-label" htmlFor={ids.query}>
            {t('patients.search.query')}
          </label>
          <input id={ids.query} className="input" value={query} maxLength={200} autoComplete="off" onChange={(e) => setQuery(e.target.value)} />
        </div>
        <div className="field">
          <label className="field-label" htmlFor={ids.phone}>
            {t('patients.search.phone')}
          </label>
          <input id={ids.phone} className="input" dir="ltr" inputMode="tel" value={phone} maxLength={20} onChange={(e) => setPhone(e.target.value)} />
        </div>
        <div className="field">
          <label className="field-label" htmlFor={ids.birth}>
            {t('patients.search.birthDate')}
          </label>
          <input id={ids.birth} className="input" type="date" dir="ltr" value={birthDate} onChange={(e) => setBirthDate(e.target.value)} />
        </div>
        <div className="field">
          <label className="field-label" htmlFor={ids.gender}>
            {t('patients.search.gender')}
          </label>
          <select id={ids.gender} className="input" value={gender} onChange={(e) => setGender(e.target.value as '' | Gender)}>
            <option value="">{t('patients.search.anyGender')}</option>
            <option value="M">{t('patients.sex.M')}</option>
            <option value="F">{t('patients.sex.F')}</option>
          </select>
        </div>
        <button type="submit" className="btn btn-primary patient-search-submit" disabled={busy} aria-busy={busy || undefined}>
          <IconSearch />
          <span>{busy ? t('patients.search.searching') : t('patients.search.submit')}</span>
        </button>
      </form>

      <section className="list-region" aria-live="polite">
        {problem && (
          <p className="form-error" role="alert">
            {t(problem)}
          </p>
        )}
        {result && result.items.length === 0 && (
          <Empty
            title={t('patients.search.empty')}
            body={t('patients.search.emptyBody')}
            action={
              <button type="button" className="btn btn-secondary" onClick={registerFromSearch}>
                {t('patients.search.registerNew')}
              </button>
            }
          />
        )}
        {result && result.items.length > 0 && (
          <>
            <DataTable columns={columns} rows={result.items} rowKey={(p) => p.id} caption={t('patients.search.caption')} />
            {result.truncated && <p className="field-hint">{t('patients.search.truncated')}</p>}
          </>
        )}
      </section>

      <WaitingList />

      {noId && <NoIdDialog onClose={() => setNoId(false)} />}
      {newPatient && (
        <NewPatientDialog initialName={newPatient.name} initialPhone={newPatient.phone} onClose={() => setNewPatient(null)} />
      )}
    </>
  );
}
