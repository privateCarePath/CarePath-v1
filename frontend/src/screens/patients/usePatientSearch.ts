import { useState } from 'react';
import { patientsApi, type Gender, type SearchResult } from '../../api/patients';
import type { MessageKey } from '../../i18n/messages';
import { codeOf, genericErrorKey } from '../../lib/apiErrors';
import { holdsLongNumber, normalizeDigitsField, normalizePhone } from '../../lib/normalize';
import { MOBILE, useAuthLost } from './shared';

/**
 * One box for a national ID (14 digits: an exact lookup, the number sent in a POST body), a file number
 * (shorter digits) or a name, which needs a second detail.
 */
export function usePatientSearch() {
  const onAuthLost = useAuthLost();
  const [result, setResult] = useState<SearchResult | null>(null);
  const [problem, setProblem] = useState<MessageKey | null>(null);
  const [busy, setBusy] = useState(false);

  async function run(find: () => Promise<SearchResult>) {
    setBusy(true);
    try {
      setResult(await find());
    } catch (err) {
      if (onAuthLost(err)) return;
      const code = codeOf(err);
      if (code === 'PATIENT_NOT_FOUND') setResult({ items: [], truncated: false });
      else if (code === 'NATIONAL_ID_INVALID') setProblem('patients.search.idInvalid');
      else if (code === 'PATIENT_LOOKUP_RATE_LIMITED' || code === 'RATE_LIMITED') setProblem('patients.search.rateLimited');
      else if (code === 'INVALID_PATIENT_SEARCH') setProblem('patients.search.needDetail');
      else setProblem(genericErrorKey(err));
    } finally {
      setBusy(false);
    }
  }

  async function search({ query, phone, birthDate = '', gender = '' }: {
    query: string;
    phone: string;
    birthDate?: string;
    gender?: '' | Gender;
  }) {
    if (busy) return;
    setProblem(null);
    setResult(null);
    const q = query.trim();
    const digits = normalizeDigitsField(q);
    if (!q) return setProblem('patients.search.needQuery');
    if (/^\d{14}$/.test(digits)) {
      return run(async () => ({ items: [await patientsApi.lookup(digits)], truncated: false }));
    }
    if (/^\d+$/.test(digits)) {
      if (digits.length > 9) return setProblem('patients.search.idInvalid');
      return run(() => patientsApi.search({ fileNo: Number(digits) }));
    }
    // A national ID goes only in a request body (review #7, findings F3 and B6).
    if (holdsLongNumber(q)) return setProblem('patients.search.numberInName');
    const mobile = normalizePhone(phone);
    if (!mobile && !birthDate && !gender) return setProblem('patients.search.needDetail');
    if (mobile && !MOBILE.test(mobile)) return setProblem('patients.search.phoneInvalid');
    return run(() =>
      patientsApi.search({ q, phone: mobile || undefined, birthDate: birthDate || undefined, gender: gender || undefined }),
    );
  }

  return { result, problem, busy, search };
}
