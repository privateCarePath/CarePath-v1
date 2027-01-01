/**
 * Starts now, and tells how many milliseconds have passed. The longer of two clocks counts: the computer's, which
 * goes on while a laptop sleeps, and the page's own, which nobody can set back.
 */
export function since(): () => number {
  const wall = Date.now();
  const own = performance.now();
  return () => Math.max(Date.now() - wall, performance.now() - own);
}
