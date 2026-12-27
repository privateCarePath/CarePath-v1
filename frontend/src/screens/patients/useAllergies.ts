import { useCallback, useEffect, useRef, useState } from 'react';
import { allergiesApi, type AllergyList } from '../../api/allergies';
import type { MessageKey } from '../../i18n/messages';
import { codeOf, genericErrorKey } from '../../lib/apiErrors';
import { useAuthLost } from './shared';

export type AllergyLoad = 'loading' | 'failed' | AllergyList;

export interface Allergies {
  load: AllergyLoad;
  /** A reading is on its way, so `load` may be old. */
  reading: boolean;
  /** Reads again. The last list stays until the answer comes; a failure takes its place. */
  refresh(): Promise<void>;
  /** Reads again with nothing to show until the answer comes. */
  reload(): Promise<void>;
  /** The list a change answered with. */
  set(list: AllergyList): void;
}

/**
 * One reading of a patient's allergies, for every place on the page that shows them. It reads again when
 * `version` changes, and never shows the list of another patient or version meanwhile. An answer that
 * comes after a newer one, or after a change, is dropped. Nothing is read without a `patientId`.
 */
export function useAllergies(patientId: number | null, version: string): Allergies {
  const onAuthLost = useAuthLost();
  const key = `${patientId}/${version}`;
  const [kept, setKept] = useState<{ key: string; load: AllergyLoad }>({ key, load: 'loading' });
  const [readingKey, setReadingKey] = useState<string | null>(null);
  const latestRead = useRef(0);

  const refresh = useCallback(async () => {
    if (patientId === null) return;
    const read = ++latestRead.current;
    setReadingKey(key);
    let load: AllergyLoad;
    try {
      load = await allergiesApi.list(patientId);
    } catch (err) {
      if (read !== latestRead.current || onAuthLost(err)) return;
      load = 'failed';
    }
    if (read !== latestRead.current) return;
    setKept({ key, load });
    setReadingKey(null);
  }, [patientId, key, onAuthLost]);

  const reload = useCallback(() => {
    setKept({ key, load: 'loading' });
    return refresh();
  }, [key, refresh]);

  const set = useCallback(
    (list: AllergyList) => {
      latestRead.current++;
      setKept({ key, load: list });
      setReadingKey(null);
    },
    [key],
  );

  useEffect(() => {
    void reload();
    return () => {
      latestRead.current++;
    };
  }, [reload]);

  return { load: kept.key === key ? kept.load : 'loading', reading: readingKey === key, refresh, reload, set };
}

const CODES = ['ALLERGY_LISTED', 'ALLERGY_LIMIT', 'ALLERGY_CHANGED', 'ALLERGY_STANDS', 'SELF_ALLERGY'] as const;

/** The line for a refused change: the code's own words where it has them, else the generic line. */
export function allergyErrorKey(err: unknown): MessageKey {
  const code = codeOf(err);
  if (code === 'PATIENT_FILE_LINKED') return 'patients.link.changed';
  if (code === 'DOCTOR_NOT_VERIFIED') return 'patients.visits.error.DOCTOR_NOT_VERIFIED';
  return (CODES as readonly string[]).includes(code) ? (`allergies.error.${code}` as MessageKey) : genericErrorKey(err);
}

export const SUBSTANCE_MAX = 200;
export const REACTION_MAX = 500;
export const REASON_MAX = 1000;
