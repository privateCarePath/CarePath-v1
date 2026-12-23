import { useState, type FormEvent } from 'react';
import { ApiError } from '../../api/http';
import { patientsApi, type Patient, type PatientSummary } from '../../api/patients';
import { Dialog } from '../../components/admin/Dialog';
import { T, useI18n } from '../../i18n/I18n';
import type { MessageKey } from '../../i18n/messages';
import { genericErrorKey } from '../../lib/apiErrors';
import { normalizeDigitsField } from '../../lib/normalize';
import { PatientName } from './PatientName';
import { useAuthLost } from './shared';
import { TextField } from './TextField';

/**
 * A doctor says that the person of this file, opened without an ID, is a patient who has their own
 * file here. With `match` it asks that at once; without it, it finds the file by its number first.
 * Nothing is linked before the yes.
 */
export function LinkFileDialog({
  file,
  match = null,
  onClose,
  onLinked,
  onStale,
}: {
  file: Patient;
  match?: PatientSummary | null;
  onClose: () => void;
  onLinked: (file: Patient) => void;
  /** The file changed since this page read it: say why, and read it again. */
  onStale: (reason: MessageKey) => void;
}) {
  const { t } = useI18n();
  const onAuthLost = useAuthLost();
  const [main, setMain] = useState<PatientSummary | null>(match);
  const [number, setNumber] = useState('');
  const [error, setError] = useState<MessageKey | undefined>();
  const [failure, setFailure] = useState<MessageKey | null>(null);
  const [busy, setBusy] = useState(false);

  async function run(step: () => Promise<void>) {
    if (busy) return;
    setBusy(true);
    setError(undefined);
    setFailure(null);
    try {
      await step();
    } catch (err) {
      if (!onAuthLost(err)) setFailure(genericErrorKey(err));
    } finally {
      setBusy(false);
    }
  }

  function find(e: FormEvent) {
    e.preventDefault();
    void run(async () => {
      const digits = normalizeDigitsField(number);
      const items = /^\d{1,9}$/.test(digits) ? (await patientsApi.search({ fileNo: Number(digits) })).items : [];
      const found = items.find((p) => p.id !== file.id && p.identifierType !== 'NONE');
      if (found) setMain(found);
      else setError('patients.link.notFound');
    });
  }

  function link(e: FormEvent, to: PatientSummary) {
    e.preventDefault();
    void run(async () => {
      try {
        onLinked(await patientsApi.link(file.id, to.id));
      } catch (err) {
        if (!(err instanceof ApiError) || err.status !== 409) throw err;
        onStale('patients.link.changed');
      }
    });
  }

  const actions = (label: MessageKey) => (
    <div className="dialog-actions">
      <button type="button" className="btn btn-secondary" onClick={onClose} disabled={busy}>
        {t('admin.cancel')}
      </button>
      <button type="submit" className="btn btn-primary" disabled={busy} aria-busy={busy || undefined}>
        {t(label)}
      </button>
    </div>
  );

  return (
    <Dialog open onClose={() => !busy && onClose()} busy={busy} title={t('patients.link.title')}>
      {failure && (
        <p className="form-error" role="alert">
          {t(failure)}
        </p>
      )}
      {main ? (
        <form key="confirm" className="link-dialog" onSubmit={(e) => link(e, main)} aria-busy={busy || undefined}>
          <p className="link-question">
            <T k="patients.link.confirm" vars={{ name: <PatientName name={main.fullName} />, fileNo: main.fileNo }} />
          </p>
          <p>{t('patients.link.effect', { fileNo: main.fileNo })}</p>
          {actions('patients.link.yes')}
        </form>
      ) : (
        <form key="find" className="link-dialog" onSubmit={find} noValidate aria-busy={busy || undefined}>
          <TextField
            label="patients.link.fileNo"
            error={error}
            dir="ltr"
            inputMode="numeric"
            autoComplete="off"
            value={number}
            maxLength={20}
            onChange={(e) => setNumber(e.target.value)}
          />
          {actions('patients.link.find')}
        </form>
      )}
    </Dialog>
  );
}
