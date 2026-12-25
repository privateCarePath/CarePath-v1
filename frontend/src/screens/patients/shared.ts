import { useCallback } from 'react';
import { useNavigate } from 'react-router-dom';
import { ApiError } from '../../api/http';
import type { MessageKey } from '../../i18n/messages';
import { codeOf } from '../../lib/apiErrors';
import { checkNationalId, normalizeDigitsField } from '../../lib/normalize';
import { useStaffSession } from '../../state/staffSession';

export const MOBILE = /^01[0125]\d{8}$/;
export const ADULT_AGE = 21;

/** Today's date in Cairo as YYYY-MM-DD: the minor rule is counted in Egyptian time, as on the server. */
export function cairoToday(now = new Date()): string {
  return new Intl.DateTimeFormat('en-CA', { timeZone: 'Africa/Cairo', year: 'numeric', month: '2-digit', day: '2-digit' }).format(now);
}

export function ageOn(birthDate: string, today: string): number {
  const [by, bm, bd] = birthDate.split('-').map(Number);
  const [ty, tm, td] = today.split('-').map(Number);
  return ty - by - (tm < bm || (tm === bm && td < bd) ? 1 : 0);
}

export interface DecodedNationalId {
  birthDate: string;
  sex: 'M' | 'F';
  age: number;
}

/**
 * Birth date and sex as the number states them, for the preview only: the server decodes the
 * number again and is the only one whose reading is stored. Null while it is not a plausible ID.
 */
export function decodeNationalId(raw: string, today = cairoToday()): DecodedNationalId | null {
  const v = normalizeDigitsField(raw);
  if (checkNationalId(v) !== null) return null;
  const year = (v[0] === '2' ? 1900 : 2000) + Number(v.slice(1, 3));
  const birthDate = `${year}-${v.slice(3, 5)}-${v.slice(5, 7)}`;
  return { birthDate, sex: Number(v[12]) % 2 === 1 ? 'M' : 'F', age: ageOn(birthDate, today) };
}

export function sexKey(gender: string | null): MessageKey | null {
  return gender === 'M' ? 'patients.sex.M' : gender === 'F' ? 'patients.sex.F' : null;
}

/**
 * A 401 that survived the refresh: the session is gone, so leave for the sign-in. A doctor refused for
 * their licence stays, and it is read again, so the strip says why.
 */
export function useAuthLost() {
  const { signOut, refreshLicence } = useStaffSession();
  const navigate = useNavigate();
  return useCallback(
    (err: unknown) => {
      if (err instanceof ApiError && err.status === 401) {
        void signOut().then(() => navigate('/staff/login', { replace: true }));
        return true;
      }
      if (codeOf(err) === 'DOCTOR_NOT_VERIFIED') void refreshLicence();
      return false;
    },
    [signOut, navigate, refreshLicence],
  );
}
