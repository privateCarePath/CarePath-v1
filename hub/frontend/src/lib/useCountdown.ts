import { useEffect, useState } from 'react';

/** Seconds left from a server-supplied `retry_after`, ticking client-side once a second. */
export function useCountdown(start?: { seconds: number; at: number }): number {
  const compute = () => (start ? Math.max(0, start.seconds - (Date.now() - start.at) / 1000) : 0);
  const [left, setLeft] = useState(compute);

  useEffect(() => {
    setLeft(compute());
    if (!start) return;
    const id = setInterval(() => {
      const next = compute();
      setLeft(next);
      if (next <= 0) clearInterval(id);
    }, 1000);
    return () => clearInterval(id);
  }, [start?.seconds, start?.at]);

  return Math.ceil(left);
}
