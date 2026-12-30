import { useCallback, useEffect, useRef, useState } from 'react';
import { appointmentsApi, type AppointmentDay } from '../../api/appointments';
import { ApiError } from '../../api/http';
import { useAuthLost } from '../patients/shared';

const EVERY = 20_000;
const refused = (err: unknown) => err instanceof ApiError && (err.status === 403 || err.status === 404);

/**
 * One doctor's day, read again every 20 seconds while the page is on screen, and at once when it comes back.
 * A read that fails keeps the list there was: `failure` says that it is old, and `at` when it was read. One that is refused takes the
 * list away: its names are no longer this person's to see. An answer for a doctor or a day
 * that is no longer shown, or one that a later read overtook, is dropped.
 */
export function useDay(doctorId: number | null, day: string | null) {
  const authLost = useRef<(err: unknown) => boolean>(() => false);
  authLost.current = useAuthLost();
  const [read, setRead] = useState<{ of: string; data: AppointmentDay | null; at: number; failure: unknown }>({
    of: '', data: null, at: 0, failure: null,
  });
  const latest = useRef(0);
  const current = useRef<() => Promise<void>>(async () => {});
  const of = `${doctorId}/${day ?? ''}`;

  const load = useCallback(async () => {
    if (doctorId === null) return;
    const mine = ++latest.current;
    try {
      const data = await appointmentsApi.day(doctorId, day);
      if (mine === latest.current) setRead({ of, data, at: Date.now(), failure: null });
    } catch (err) {
      if (mine !== latest.current || authLost.current(err)) return;
      setRead((was) => ({ ...was, of, data: was.of === of && !refused(err) ? was.data : null, failure: err }));
    }
  }, [doctorId, day, of]);

  useEffect(() => {
    current.current = load;
    const look = () => {
      if (document.visibilityState === 'visible') void load();
    };
    void load();
    const timer = setInterval(look, EVERY);
    document.addEventListener('visibilitychange', look);
    return () => {
      clearInterval(timer);
      document.removeEventListener('visibilitychange', look);
      latest.current++;
    };
  }, [load]);

  /** Reads the list on screen now, also when called by a step that began on another one. */
  const reload = useCallback(() => current.current(), []);

  const shown = read.of === of;
  return { data: shown ? read.data : null, at: read.at, failure: shown ? read.failure : null, reload };
}
