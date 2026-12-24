import type { FormEvent } from 'react';
import { useNavigate } from 'react-router-dom';
import { patientsApi, type Patient, type PatientSummary } from '../../api/patients';
import { Dialog } from '../../components/admin/Dialog';
import { useI18n } from '../../i18n/I18n';
import type { MessageKey } from '../../i18n/messages';
import { codeOf } from '../../lib/apiErrors';
import { DuplicateNotice } from './DuplicateNotice';
import { IdentityFields } from './IdentityFields';
import { usePerson } from './usePerson';

/**
 * Adds the ID to a file that was opened without one, with the name and mobile a normal file needs.
 * The file keeps its number and visits. A patient already here offers their own file, and a doctor
 * can say that it is the same person (`onSamePerson`).
 */
export function AddIdDialog({
  file,
  onClose,
  onAdded,
  onStale,
  onSamePerson,
}: {
  file: Patient;
  onClose: () => void;
  onAdded: (patient: Patient) => void;
  /** The file changed since this page read it: say why, and read it again. */
  onStale: (reason: MessageKey) => void;
  /** Left out for someone who isn't a doctor: they are told to ask one. */
  onSamePerson?: (match: PatientSummary) => void;
}) {
  const { t } = useI18n();
  const navigate = useNavigate();
  const person = usePerson({ name: file.fullName ?? '', phone: file.phone ?? '' }, 'patients.noId.addMinor');
  const { busy, failure } = person;

  function openFile(id: number) {
    onClose();
    navigate(`/staff/patients/${id}`);
  }

  function submit(e: FormEvent) {
    e.preventDefault();
    void person.submit(async (who) => {
      try {
        onAdded(await patientsApi.addIdentity(file.id, who));
      } catch (err) {
        const code = codeOf(err);
        if (code === 'PATIENT_HAS_ID') onStale('patients.noId.hasId');
        else if (code === 'PATIENT_FILE_LINKED') onStale('patients.link.changed');
        else throw err;
      }
    });
  }

  return (
    <Dialog open onClose={() => !busy && onClose()} busy={busy} variant="sheet" title={t('patients.noId.addTitle')}>
      <form onSubmit={submit} noValidate className="form-grid" aria-busy={busy || undefined}>
        {failure && (
          <p className="form-error span-2" role="alert">
            {t(failure)}
          </p>
        )}
        <IdentityFields person={person} sexOnFile={file.gender} />
        <DuplicateNotice
          duplicate={person.duplicate}
          different={person.different}
          onDifferent={person.setDifferent}
          onOpen={openFile}
          onLeave={onClose}
          onSamePerson={onSamePerson}
          askDoctor={!onSamePerson}
        />
        <div className="dialog-actions span-2">
          <button type="button" className="btn btn-secondary" onClick={onClose} disabled={busy}>
            {t('admin.cancel')}
          </button>
          <button type="submit" className="btn btn-primary" disabled={busy || person.minor} aria-busy={busy || undefined}>
            {busy ? t('patients.noId.adding') : t('patients.noId.add')}
          </button>
        </div>
      </form>
    </Dialog>
  );
}
