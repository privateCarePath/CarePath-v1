import { useCallback, useEffect, useRef, useState } from 'react';
import { appointmentsApi, type AppointmentDay } from '../../api/appointments';
import { useAuthLost } from '../patients/shared';

const EVERY = 30_000;

/**
 * One doctor's day, read again every half minute while the page is on screen, and at once when it comes back.
 * A read that fails keeps the list there was: `failure` says that it may be old. An answer for a doctor or a day
 * that is no longer shown, or one that a later read overtook, is dropped.
 */
export function useDay(doctorId: number | null, day: string | null) {
  const authLost = useRef<(err: unknown) => boolean>(() => false);
  authLost.current = useAuthLost();
  const [read, setRead] = useState<{ of: string; data: AppointmentDay | null; failure: unknown }>({
    of: '', data: null, failure: null,
  });
  const latest = useRef(0);
  const of = `${doctorId}/${day ?? ''}`;

  const reload = useCallback(async () => {
    if (doctorId === null) return;
    const mine = ++latest.current;
    try {
      const data = await appointmentsApi.day(doctorId, day);
      if (mine === latest.current) setRead({ of, data, failure: null });
    } catch (err) {
      if (mine !== latest.current || authLost.current(err)) return;
      setRead((was) => ({ of, data: was.of === of ? was.data : null, failure: err }));
    }
  }, [doctorId, day, of]);

  useEffect(() => {
    const look = () => {
      if (document.visibilityState === 'visible') void reload();
    };
    void reload();
    const timer = setInterval(look, EVERY);
    document.addEventListener('visibilitychange', look);
    return () => {
      clearInterval(timer);
      document.removeEventListener('visibilitychange', look);
      latest.current++;
    };
  }, [reload]);

  const shown = read.of === of;
  return { data: shown ? read.data : null, failure: shown ? read.failure : null, reload };
}
