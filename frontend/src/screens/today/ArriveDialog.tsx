import { useState } from 'react';
import type { Appointment } from '../../api/appointments';
import { Dialog } from '../../components/admin/Dialog';
import { T, useI18n } from '../../i18n/I18n';
import { NewPatientDialog } from '../patients/NewPatientDialog';
import { FindFile } from './FindFile';

/**
 * Someone booked by phone is here: they need a file before they can wait. It looks for one with the name and
 * mobile they gave, since the caller may not have known that they have one; else they are registered.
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
  const name = row.fullName ?? '';
  const phone = row.phone ?? '';

  if (registering) {
    return <NewPatientDialog initialName={name} initialPhone={phone} onClose={onClose} onPatient={onFile} />;
  }
  return (
    <Dialog open onClose={onClose} variant="sheet" title={<T k="today.arrivedTitle" vars={{ name }} />}>
      <p className="arrive-intro">{t('today.arrivedIntro')}</p>
      <FindFile initial={{ name, phone }} pick="patients.useFile" onPick={(patient) => onFile(patient.id)} />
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
