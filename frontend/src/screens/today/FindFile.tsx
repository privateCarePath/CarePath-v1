import { useEffect, useId, useRef, useState, type KeyboardEvent } from 'react';
import type { PatientSummary } from '../../api/patients';
import { useI18n } from '../../i18n/I18n';
import type { MessageKey } from '../../i18n/messages';
import { PatientName } from '../patients/PatientName';
import { usePatientSearch } from '../patients/usePatientSearch';

/**
 * Finds one of the clinic's files inside another form: a national ID, a file number, or a name with the mobile.
 * With an `initial` name and mobile it looks at once.
 */
export function FindFile({
  initial,
  pick,
  onPick,
  disabled = false,
}: {
  initial?: { name: string; phone: string };
  pick: MessageKey;
  onPick: (patient: PatientSummary) => void;
  disabled?: boolean;
}) {
  const { t } = useI18n();
  const base = useId();
  const [query, setQuery] = useState(initial?.name ?? '');
  const [phone, setPhone] = useState(initial?.phone ?? '');
  const { result, problem, busy, search } = usePatientSearch();
  const looked = useRef(false);

  useEffect(() => {
    if (looked.current || !initial) return;
    looked.current = true;
    void search({ query: initial.name, phone: initial.phone });
  });

  /** Enter looks for the patient; the form around it isn't ready to be sent yet. */
  function onKey(e: KeyboardEvent) {
    if (e.key !== 'Enter') return;
    e.preventDefault();
    void search({ query, phone });
  }

  return (
    <div className="find-file span-2">
      <div className="find-file-fields">
        <div className="field">
          <label className="field-label" htmlFor={`${base}-q`}>
            {t('patients.search.query')}
          </label>
          <input id={`${base}-q`} className="input" value={query} maxLength={200} autoComplete="off" onKeyDown={onKey} onChange={(e) => setQuery(e.target.value)} />
        </div>
        <div className="field">
          <label className="field-label" htmlFor={`${base}-p`}>
            {t('patients.search.phone')}
          </label>
          <input id={`${base}-p`} className="input" dir="ltr" inputMode="tel" value={phone} maxLength={20} autoComplete="off" onKeyDown={onKey} onChange={(e) => setPhone(e.target.value)} />
        </div>
        <button type="button" className="btn btn-secondary" disabled={busy || disabled} onClick={() => void search({ query, phone })}>
          {busy ? t('patients.search.searching') : t('patients.search.submit')}
        </button>
      </div>
      <div aria-live="polite">
        {problem && (
          <p className="form-error" role="alert">
            {t(problem)}
          </p>
        )}
        {result?.items.length === 0 && <p className="field-hint">{t('patients.search.empty')}</p>}
        {result && result.items.length > 0 && (
          <ul className="candidates find-file-found">
            {result.items.map((p) => (
              <li key={p.id}>
                <span>
                  <strong id={`${base}-${p.id}`}>
                    <PatientName name={p.fullName} />
                  </strong>
                  <span className="cell-sub">
                    {[t('today.fileNo', { n: p.fileNo }), p.age === null ? null : t('patients.age', { age: p.age })].filter(Boolean).join(' · ')}
                    {p.phoneLast4 && (
                      <>
                        {' · '}
                        <bdi dir="ltr">{`•••• ${p.phoneLast4}`}</bdi>
                      </>
                    )}
                  </span>
                </span>
                <button
                  type="button"
                  id={`${base}-${p.id}-pick`}
                  className="btn btn-secondary btn-sm"
                  aria-labelledby={`${base}-${p.id}-pick ${base}-${p.id}`}
                  disabled={disabled}
                  onClick={() => onPick(p)}
                >
                  {t(pick)}
                </button>
              </li>
            ))}
          </ul>
        )}
        {result?.truncated && <p className="field-hint">{t('patients.search.truncated')}</p>}
      </div>
    </div>
  );
}
