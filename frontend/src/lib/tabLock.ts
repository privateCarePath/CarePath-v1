// A lock shared by every tab of this origin (Web Locks). The refresh cookie is shared too, and the
// backend rotates it on every refresh and treats a second presenter of the same cookie as theft.
// Two tabs opened at once would otherwise both present it and end every session (review #7,
// findings F7 and B3). The tab that waits sends the rotated cookie the first one received.

/** Runs fn while holding the named lock; where Web Locks are missing, runs it at once. */
export function withTabLock<T>(name: string, fn: () => Promise<T>): Promise<T> {
  const locks = typeof navigator === 'undefined' ? undefined : navigator.locks;
  return locks ? locks.request(name, fn) : fn();
}
