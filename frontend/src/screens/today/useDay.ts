import { useCallback, useEffect, useRef, useState } from 'react';
import { appointmentsApi, type AppointmentDay } from '../../api/appointments';
import { ApiError } from '../../api/http';
import { useAuthLost } from '../patients/shared';

const EVERY = 20_000;
/** Two reads should have come by then. */
const OLD = 2 * EVERY;
/** A page that comes back on screen gets this long to read the list before it is called old. */
const COMES_BACK = 3_000;
const refused = (err: unknown) => err instanceof ApiError && (err.status === 403 || err.status === 404);

interface Read {
  of: string;
  data: AppointmentDay | null;
  at: number;
  old: boolean;
  failure: unknown;
}

/**
 * One doctor's day, read again every 20 seconds while the page is on screen, and at once when it comes back.
 * A read that fails keeps the list there was, and so does one that isn't answered: `old` then says that it can't be
 * trusted, and `at` when it was read. One that is refused takes the list away: its names are no longer this person's
 * to see. An answer for a doctor or a day that is no longer shown, or one that a later read overtook, is dropped.
 */
export function useDay(doctorId: number | null, day: string | null) {
  const authLost = useRef<(err: unknown) => boolean>(() => false);
  authLost.current = useAuthLost();
  const [read, setRead] = useState<Read>({ of: '', data: null, at: 0, old: false, failure: null });
  const latest = useRef(0);
  const asking = useRef(false);
  const current = useRef<() => Promise<void>>(async () => {});
  const of = `${doctorId}/${day ?? ''}`;

  const load = useCallback(async () => {
    if (doctorId === null) return;
    const mine = ++latest.current;
    asking.current = true;
    try {
      const data = await appointmentsApi.day(doctorId, day);
      if (mine === latest.current) setRead({ of, data, at: Date.now(), old: false, failure: null });
    } catch (err) {
      if (mine !== latest.current || authLost.current(err)) return;
      setRead((was) => {
        const kept = was.of === of && !refused(err) ? was.data : null;
        return { of, data: kept, at: was.at, old: kept !== null, failure: err };
      });
    } finally {
      if (mine === latest.current) asking.current = false;
    }
  }, [doctorId, day, of]);

  useEffect(() => {
    current.current = load;
    // One that is still on its way isn't overtaken by the clock: it would never be seen to fail.
    const again = () => {
      if (document.visibilityState === 'visible' && !asking.current) void load();
    };
    const age = () => setRead((was) => (was.data !== null && !was.old && Date.now() - was.at >= OLD ? { ...was, old: true } : was));
    let back: ReturnType<typeof setTimeout> | undefined;
    const look = () => {
      again();
      clearTimeout(back);
      back = setTimeout(age, COMES_BACK);
    };
    void load();
    const timer = setInterval(() => {
      if (document.visibilityState === 'visible') age();
      again();
    }, EVERY);
    document.addEventListener('visibilitychange', look);
    return () => {
      clearInterval(timer);
      clearTimeout(back);
      document.removeEventListener('visibilitychange', look);
      latest.current++;
      asking.current = false;
    };
  }, [load]);

  /** Reads the list on screen now, also when called by a step that began on another one. */
  const reload = useCallback(() => current.current(), []);

  const shown = read.of === of;
  return { data: shown ? read.data : null, at: read.at, old: shown && read.old, failure: shown ? read.failure : null, reload };
}
