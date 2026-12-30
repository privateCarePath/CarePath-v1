import { useState } from 'react';
import type { Appointment } from '../../api/appointments';
import { Dialog } from '../../components/admin/Dialog';
import { T, useI18n } from '../../i18n/I18n';
import { NewPatientDialog } from '../patients/NewPatientDialog';
import { FindFile } from './FindFile';

/**
 * Someone booked by phone is here: they need a file before they can wait. It looks for one with the name and
 * mobile they gave, since the caller may not have known that they have one; else they are registered.
 * Someone who already has a file is here because it is the wrong one.
 */
export function ArriveDialog({
  row,
  onFile,
  onClose,
}: {
  row: Appointment;
  onFile: (patientId: number) => void;
  onClose: () => void;
}) {
  const { t } = useI18n();
  const [registering, setRegistering] = useState(false);
  const wrong = row.patientId !== null;
  const name = row.fullName ?? t('patients.noId.unidentified');
  // What the wrong file says is somebody else's.
  const given = wrong ? undefined : { name: row.fullName ?? '', phone: row.phone ?? '' };

  if (registering) {
    return <NewPatientDialog initialName={given?.name} initialPhone={given?.phone} onClose={onClose} onPatient={(patient) => onFile(patient.id)} />;
  }
  return (
    <Dialog open onClose={onClose} variant="sheet" title={<T k={wrong ? 'today.wrongFileTitle' : 'today.arrivedTitle'} vars={{ name }} />}>
      <p className="arrive-intro">{t(wrong ? 'today.wrongFileIntro' : 'today.arrivedIntro')}</p>
      <FindFile initial={given} pick="patients.useFile" onPick={(patient) => onFile(patient.id)} />
      <div className="dialog-actions">
        <button type="button" className="btn btn-secondary" onClick={onClose}>
          {t('admin.cancel')}
        </button>
        <button type="button" className="btn btn-primary" onClick={() => setRegistering(true)}>
          {t('today.registerNew')}
        </button>
      </div>
    </Dialog>
  );
}
