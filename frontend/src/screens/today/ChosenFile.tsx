import { useRef } from 'react';
import type { PatientSummary } from '../../api/patients';
import { T, useI18n } from '../../i18n/I18n';
import { FindFile } from './FindFile';

export type Chosen = Pick<PatientSummary, 'id' | 'fileNo' | 'fullName'>;

/** A patient's file inside a form: the search for it, then who was chosen and a way to choose again. */
export function ChosenFile({ chosen, onChange }: { chosen: Chosen | null; onChange: (patient: Chosen | null) => void }) {
  const { t } = useI18n();
  const change = useRef<HTMLButtonElement>(null);
  if (chosen === null) {
    return (
      <FindFile
        pick="today.choose"
        onPick={(patient) => {
          onChange(patient);
          // The button that was pressed is gone.
          setTimeout(() => change.current?.focus());
        }}
      />
    );
  }
  return (
    <div className="notice notice-accent span-2 chosen-file">
      <p>
        <T k="today.chosen" vars={{ name: chosen.fullName ?? t('patients.noId.unidentified'), n: chosen.fileNo }} />
      </p>
      <button ref={change} type="button" className="btn btn-secondary btn-sm" onClick={() => onChange(null)}>
        {t('today.chooseOther')}
      </button>
    </div>
  );
}
