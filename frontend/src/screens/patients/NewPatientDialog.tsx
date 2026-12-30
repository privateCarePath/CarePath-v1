import { useState, type FormEvent } from 'react';
import { useNavigate } from 'react-router-dom';
import { patientsApi, type PatientSummary } from '../../api/patients';
import { Dialog } from '../../components/admin/Dialog';
import { useI18n } from '../../i18n/I18n';
import { DuplicateNotice } from './DuplicateNotice';
import { IdentityFields } from './IdentityFields';
import { TextField } from './TextField';
import { usePerson } from './usePerson';

/**
 * Registers one patient: national ID (birth date and sex read from the number) or passport (with
 * the 21-or-older tick). A patient already here offers their file; a likely match lists the
 * candidates until the user says this is a different person. A sheet on phones. With `onPatient` the
 * patient, new or found, goes back to the page that asked instead of opening their file.
 */
export function NewPatientDialog({
  initialName = '',
  initialPhone = '',
  onClose,
  onPatient,
}: {
  initialName?: string;
  initialPhone?: string;
  onClose: () => void;
  onPatient?: (patient: Pick<PatientSummary, 'id' | 'fileNo' | 'fullName'>) => void;
}) {
  const { t } = useI18n();
  const navigate = useNavigate();
  const person = usePerson({ name: initialName, phone: initialPhone }, 'patients.form.minor');
  const [address, setAddress] = useState('');
  const [governorate, setGovernorate] = useState('');
  const { busy, failure } = person;

  function openFile(id: number) {
    onClose();
    navigate(`/staff/patients/${id}`);
  }

  function submit(e: FormEvent) {
    e.preventDefault();
    void person.submit(async (who) => {
      const patient = await patientsApi.register({
        ...who,
        address: address.trim() || undefined,
        governorate: governorate.trim() || undefined,
      });
      if (onPatient) onPatient(patient);
      else openFile(patient.id);
    });
  }

  return (
    <Dialog open onClose={() => !busy && onClose()} busy={busy} variant="sheet" title={t('patients.form.title')}>
      <form onSubmit={submit} noValidate className="form-grid" aria-busy={busy || undefined}>
        {failure && (
          <p className="form-error span-2" role="alert">
            {t(failure)}
          </p>
        )}
        <IdentityFields person={person} />
        <TextField half label="patients.form.address" value={address} maxLength={500} onChange={(e) => setAddress(e.target.value)} />
        <TextField half label="patients.form.governorate" value={governorate} maxLength={50} onChange={(e) => setGovernorate(e.target.value)} />
        <DuplicateNotice
          duplicate={person.duplicate}
          different={person.different}
          onDifferent={person.setDifferent}
          onOpen={openFile}
          onLeave={onClose}
          onUse={onPatient}
        />
        <div className="dialog-actions span-2">
          <button type="button" className="btn btn-secondary" onClick={onClose} disabled={busy}>
            {t('admin.cancel')}
          </button>
          <button type="submit" className="btn btn-primary" disabled={busy || person.minor} aria-busy={busy || undefined}>
            {busy ? t('patients.form.submitting') : t('patients.form.submit')}
          </button>
        </div>
      </form>
    </Dialog>
  );
}
