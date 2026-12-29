import { useId } from 'react';
import { Link } from 'react-router-dom';
import type { Duplicate, PatientSummary } from '../../api/patients';
import { useI18n } from '../../i18n/I18n';
import { PatientName } from './PatientName';

/**
 * The patient this clinic already has, with a way to their file; or likely matches, to look at or to
 * tick away as a different person. `onLeave` closes the form around it. In a file without an ID the
 * patient's own file can be linked to it: `onSamePerson` starts that for a doctor, and `askDoctor`
 * tells anyone else who can. A match without an ID can't be linked to, so it only says that it has none.
 */
export function DuplicateNotice({
  duplicate,
  different,
  onDifferent,
  onOpen,
  onLeave,
  onSamePerson,
  onUse,
  askDoctor = false,
}: {
  duplicate: Duplicate | null;
  different: boolean;
  onDifferent: (different: boolean) => void;
  onOpen: (id: number) => void;
  onLeave: () => void;
  onSamePerson?: (match: PatientSummary) => void;
  /** Takes the match back to the page that asked for a patient, instead of opening their file. */
  onUse?: (match: PatientSummary) => void;
  askDoctor?: boolean;
}) {
  const { t } = useI18n();
  const base = useId();
  if (!duplicate) return null;
  return (
    <div className="notice notice-warn span-2 duplicate-box" role="alert">
      {duplicate.kind === 'exists' ? (
        <div>
          <p>{t('patients.form.exists', { fileNo: duplicate.match.fileNo })}</p>
          {askDoctor && <p>{t('patients.link.askDoctor')}</p>}
          <div className="notice-actions">
            {onUse ? (
              <button type="button" className="btn btn-secondary btn-sm" onClick={() => onUse(duplicate.match)}>
                {t('patients.useFile')}
              </button>
            ) : (
              <button type="button" className="btn btn-secondary btn-sm" onClick={() => onOpen(duplicate.match.id)}>
                {t('patients.form.openFile')}
              </button>
            )}
            {onSamePerson && (
              <button type="button" className="btn btn-secondary btn-sm" onClick={() => onSamePerson(duplicate.match)}>
                {t('patients.link.start')}
              </button>
            )}
          </div>
        </div>
      ) : (
        <div>
          <p>{t('patients.form.possible')}</p>
          <ul className="candidates">
            {duplicate.candidates.map((c) => (
              <li key={c.id}>
                {onUse ? (
                  <strong id={`${base}-${c.id}`}>
                    <PatientName name={c.fullName} />
                  </strong>
                ) : (
                  <Link id={`${base}-${c.id}`} className="row-link" to={`/staff/patients/${c.id}`} onClick={() => onLeave()}>
                    <PatientName name={c.fullName} />
                  </Link>
                )}
                {c.identifierType === 'NONE' && <span className="tag tag-neutral name-tag">{t('patients.noId.tag')}</span>}
                <span className="cell-sub">
                  {[t('patients.form.candidate', { fileNo: c.fileNo }), c.age === null ? null : t('patients.age', { age: c.age })]
                    .filter(Boolean)
                    .join(' · ')}
                  {c.phoneLast4 && (
                    <>
                      {' · '}
                      <bdi dir="ltr">{`•••• ${c.phoneLast4}`}</bdi>
                    </>
                  )}
                </span>
                {onUse && (
                  <button
                    type="button"
                    id={`${base}-${c.id}-use`}
                    className="btn btn-secondary btn-sm"
                    aria-labelledby={`${base}-${c.id}-use ${base}-${c.id}`}
                    onClick={() => onUse(c)}
                  >
                    {t('patients.useFile')}
                  </button>
                )}
                {onSamePerson && c.identifierType !== 'NONE' && (
                  // Named with the match, so the buttons can be told apart by ear.
                  <button
                    type="button"
                    id={`${base}-${c.id}-same`}
                    className="btn btn-secondary btn-sm"
                    aria-labelledby={`${base}-${c.id}-same ${base}-${c.id}`}
                    onClick={() => onSamePerson(c)}
                  >
                    {t('patients.link.start')}
                  </button>
                )}
              </li>
            ))}
          </ul>
          {askDoctor && duplicate.candidates.some((c) => c.identifierType !== 'NONE') && (
            <p>{t('patients.link.askDoctor')}</p>
          )}
          <label className="check">
            <input type="checkbox" checked={different} onChange={(e) => onDifferent(e.target.checked)} />
            {t('patients.form.different')}
          </label>
        </div>
      )}
    </div>
  );
}
