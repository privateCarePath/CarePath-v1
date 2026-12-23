import { Link } from 'react-router-dom';
import type { Duplicate, PatientSummary } from '../../api/patients';
import { useI18n } from '../../i18n/I18n';
import { PatientName } from './PatientName';

/**
 * The patient this clinic already has, with a way to their file; or likely matches, to look at or to
 * tick away as a different person. `onLeave` closes the form around it. In a file without an ID the
 * patient's own file can be linked to it: `onSamePerson` starts that for a doctor, and `askDoctor`
 * tells anyone else who can.
 */
export function DuplicateNotice({
  duplicate,
  different,
  onDifferent,
  onOpen,
  onLeave,
  onSamePerson,
  askDoctor = false,
}: {
  duplicate: Duplicate | null;
  different: boolean;
  onDifferent: (different: boolean) => void;
  onOpen: (id: number) => void;
  onLeave: () => void;
  onSamePerson?: (match: PatientSummary) => void;
  askDoctor?: boolean;
}) {
  const { t } = useI18n();
  if (!duplicate) return null;
  return (
    <div className="notice notice-warn span-2 duplicate-box" role="alert">
      {duplicate.kind === 'exists' ? (
        <div>
          <p>{t('patients.form.exists', { fileNo: duplicate.match.fileNo })}</p>
          {askDoctor && <p>{t('patients.link.askDoctor')}</p>}
          <div className="notice-actions">
            <button type="button" className="btn btn-secondary btn-sm" onClick={() => onOpen(duplicate.match.id)}>
              {t('patients.form.openFile')}
            </button>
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
                <Link className="row-link" to={`/staff/patients/${c.id}`} onClick={() => onLeave()}>
                  <PatientName name={c.fullName} />
                </Link>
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
              </li>
            ))}
          </ul>
          <label className="check">
            <input type="checkbox" checked={different} onChange={(e) => onDifferent(e.target.checked)} />
            {t('patients.form.different')}
          </label>
        </div>
      )}
    </div>
  );
}
