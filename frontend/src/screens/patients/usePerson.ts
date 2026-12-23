import { useState } from 'react';
import { duplicateOf, type Duplicate, type IdentifiedPerson, type IdType } from '../../api/patients';
import type { MessageKey } from '../../i18n/messages';
import { codeOf, fieldErrorsOf, genericErrorKey } from '../../lib/apiErrors';
import { checkNationalId, holdsLongNumber, normalizeDigitsField, normalizePhone, toWesternDigits } from '../../lib/normalize';
import { ADULT_AGE, decodeNationalId, MOBILE, useAuthLost } from './shared';

type Field = 'nid' | 'passport' | 'adult' | 'name' | 'phone';
type Errors = Partial<Record<Field, MessageKey>>;

interface Form {
  idType: IdType;
  nid: string;
  passport: string;
  adult: boolean;
  name: string;
  phone: string;
}

const SERVER_FIELDS: Record<string, Field> = {
  national_id: 'nid',
  passport_number: 'passport',
  full_name: 'name',
  phone: 'phone',
  adult_attested: 'adult',
};

function read(form: Form): { errors: Errors; person: IdentifiedPerson } {
  const errors: Errors = {};
  const fullName = form.name.trim();
  const phone = normalizePhone(form.phone);
  const nationalId = normalizeDigitsField(form.nid);
  const passportNumber = toWesternDigits(form.passport).replace(/\s+/g, '').toUpperCase();
  if (form.idType === 'NATIONAL_ID') {
    if (checkNationalId(nationalId) !== null) errors.nid = 'patients.search.idInvalid';
  } else {
    if (!/^[A-Z0-9]{5,20}$/.test(passportNumber)) errors.passport = 'patients.form.passportInvalid';
    if (!form.adult) errors.adult = 'patients.form.adultRequired';
  }
  if (fullName.length < 2) errors.name = 'patients.form.nameInvalid';
  else if (holdsLongNumber(fullName)) errors.name = 'patients.noId.longNumber';
  if (!MOBILE.test(phone)) errors.phone = 'patients.search.phoneInvalid';
  const id = form.idType === 'NATIONAL_ID' ? { nationalId } : { passportNumber, adultAttested: true };
  return { errors, person: { identifierType: form.idType, ...id, fullName, phone } };
}

/**
 * A person with their ID, as registering and adding the ID to a file both ask for it: what is typed,
 * what is wrong with it, and the patient (or likely matches) the clinic already has.
 * `minorMessage` is what being under 21 means here.
 */
export function usePerson(initial: { name: string; phone: string }, minorMessage: MessageKey) {
  const onAuthLost = useAuthLost();
  const [form, setForm] = useState<Form>({ idType: 'NATIONAL_ID', nid: '', passport: '', adult: false, ...initial });
  const [errors, setErrors] = useState<Errors>({});
  const [failure, setFailure] = useState<MessageKey | null>(null);
  const [duplicate, setDuplicate] = useState<Duplicate | null>(null);
  const [different, setDifferent] = useState(false);
  const [busy, setBusy] = useState(false);

  const decoded = form.idType === 'NATIONAL_ID' ? decodeNationalId(form.nid) : null;
  const minor = decoded !== null && decoded.age < ADULT_AGE;

  /**
   * The duplicate warning and its "different person" tick answered for the details as they were;
   * a change to who this is asks the server again (review #7, finding F6).
   */
  function change(patch: Partial<Form>) {
    setForm((f) => ({ ...f, ...patch }));
    if (patch.adult === undefined) {
      setDuplicate(null);
      setDifferent(false);
    }
    if (patch.idType) setErrors({});
  }

  /** Checks what is typed and hands it to `save`; a refusal shows where it belongs. */
  async function submit(save: (person: IdentifiedPerson) => Promise<void>) {
    if (busy) return;
    const { errors: found, person } = read(form);
    setErrors(found);
    setFailure(null);
    if (Object.keys(found).length > 0 || minor) return;

    setBusy(true);
    try {
      await save({ ...person, acknowledgeDuplicateWarning: different });
    } catch (err) {
      if (onAuthLost(err)) return;
      const dup = duplicateOf(err);
      if (dup) {
        setDuplicate(dup);
        setDifferent(false);
        return;
      }
      const code = codeOf(err);
      if (code === 'MINOR_NOT_SUPPORTED_IN_BETA') setFailure(minorMessage);
      else if (code === 'NATIONAL_ID_INVALID') setErrors({ nid: 'patients.search.idInvalid' });
      else if (code === 'ADULT_ATTESTATION_REQUIRED') setErrors({ adult: 'patients.form.adultRequired' });
      else if (code === 'VALIDATION_ERROR') {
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

  return { form, change, errors, failure, decoded, minor, minorMessage, duplicate, different, setDifferent, busy, submit };
}

export type PersonState = ReturnType<typeof usePerson>;
