import { useId, useState, type FormEvent } from 'react';
import { useNavigate } from 'react-router-dom';
import { duplicateOf, patientsApi, type Duplicate, type Gender } from '../../api/patients';
import { Dialog } from '../../components/admin/Dialog';
import { useI18n } from '../../i18n/I18n';
import type { MessageKey } from '../../i18n/messages';
import { codeOf, fieldErrorsOf, genericErrorKey } from '../../lib/apiErrors';
import { holdsLongNumber, normalizePhone } from '../../lib/normalize';
import { DuplicateNotice } from './DuplicateNotice';
import { MOBILE, useAuthLost } from './shared';
import { TextField } from './TextField';

type Field = 'name' | 'phone' | 'description';
type Errors = Partial<Record<Field, MessageKey>>;

const SERVER_FIELDS: Record<string, Field> = { full_name: 'name', phone: 'phone', description: 'description' };

/**
 * Opens a file for someone with no ID on hand: every field may stay empty. When a name and a mobile
 * match a patient here, that file is shown first, as in the New patient form.
 */
export function NoIdDialog({ onClose }: { onClose: () => void }) {
  const { t } = useI18n();
  const navigate = useNavigate();
  const onAuthLost = useAuthLost();
  const sexId = useId();
  const [name, setName] = useState('');
  const [phone, setPhone] = useState('');
  const [gender, setGender] = useState<'' | Gender>('');
  const [description, setDescription] = useState('');
  const [errors, setErrors] = useState<Errors>({});
  const [failure, setFailure] = useState<MessageKey | null>(null);
  const [duplicate, setDuplicate] = useState<Duplicate | null>(null);
  const [different, setDifferent] = useState(false);
  const [busy, setBusy] = useState(false);

  /** The duplicate warning and its tick answered for the name and mobile as they were. */
  function editPerson(set: (value: string) => void, value: string) {
    set(value);
    setDuplicate(null);
    setDifferent(false);
  }

  function openFile(id: number) {
    onClose();
    navigate(`/staff/patients/${id}`);
  }

  async function submit(e: FormEvent) {
    e.preventDefault();
    if (busy) return;
    const fullName = name.trim();
    const mobile = normalizePhone(phone);
    const found: Errors = {};
    if (fullName.length === 1) found.name = 'patients.form.nameInvalid';
    else if (holdsLongNumber(fullName)) found.name = 'patients.noId.longNumber';
    if (mobile && !MOBILE.test(mobile)) found.phone = 'patients.search.phoneInvalid';
    if (holdsLongNumber(description)) found.description = 'patients.noId.longNumber';
    setErrors(found);
    setFailure(null);
    if (Object.keys(found).length > 0) return;

    setBusy(true);
    try {
      const patient = await patientsApi.openWithoutId({
        fullName: fullName || undefined,
        phone: mobile || undefined,
        gender: gender || undefined,
        description: description.trim() || undefined,
        acknowledgeDuplicateWarning: different || undefined,
      });
      openFile(patient.id);
    } catch (err) {
      if (onAuthLost(err)) return;
      const dup = duplicateOf(err);
      if (dup) {
        setDuplicate(dup);
        setDifferent(false);
      } else if (codeOf(err) === 'VALIDATION_ERROR') {
        const mapped: Errors = {};
        for (const key of Object.keys(fieldErrorsOf(err))) {
          const field = SERVER_FIELDS[key];
          if (field) mapped[field] = 'form.checkFields';
        }
        setErrors(mapped);
        setFailure('form.checkFields');
      } else setFailure(genericErrorKey(err));
    } finally {
      setBusy(false);
    }
  }

  return (
    <Dialog open onClose={() => !busy && onClose()} busy={busy} variant="sheet" title={t('patients.noId.title')}>
      <form onSubmit={submit} noValidate className="form-grid" aria-busy={busy || undefined}>
        <div className="span-2 no-id-intro">
          <p>{t('patients.noId.intro')}</p>
          <p className="text-muted">{t('patients.noId.minor')}</p>
        </div>
        {failure && (
          <p className="form-error span-2" role="alert">
            {t(failure)}
          </p>
        )}
        <TextField
          label="patients.form.name"
          error={errors.name}
          value={name}
          maxLength={200}
          onChange={(e) => editPerson(setName, e.target.value)}
        />
        <TextField
          half
          label="patients.form.phone"
          error={errors.phone}
          dir="ltr"
          inputMode="tel"
          value={phone}
          maxLength={20}
          onChange={(e) => editPerson(setPhone, e.target.value)}
        />
        <div className="field">
          <label className="field-label" htmlFor={sexId}>
            {t('patients.col.sex')}
          </label>
          <select id={sexId} className="input" value={gender} onChange={(e) => setGender(e.target.value as '' | Gender)}>
            <option value="">{t('patients.noId.sexUnknown')}</option>
            <option value="M">{t('patients.sex.M')}</option>
            <option value="F">{t('patients.sex.F')}</option>
          </select>
        </div>
        <TextField
          label="patients.noId.description"
          error={errors.description}
          dir={description ? 'auto' : undefined}
          value={description}
          maxLength={200}
          onChange={(e) => setDescription(e.target.value)}
        >
          <span className="field-hint">{t('patients.noId.descriptionHint')}</span>
        </TextField>
        <DuplicateNotice
          duplicate={duplicate}
          different={different}
          onDifferent={setDifferent}
          onOpen={openFile}
          onLeave={onClose}
        />
        <div className="dialog-actions span-2">
          <button type="button" className="btn btn-secondary" onClick={onClose} disabled={busy}>
            {t('admin.cancel')}
          </button>
          <button type="submit" className="btn btn-primary" disabled={busy} aria-busy={busy || undefined}>
            {busy ? t('patients.noId.submitting') : t('patients.noId.submit')}
          </button>
        </div>
      </form>
    </Dialog>
  );
}
