// Test helper: a Web Locks stand-in whose grant the test controls (jsdom has no navigator.locks).
export function holdTabLocks() {
  let grant!: () => void;
  const granted = new Promise<void>((resolve) => (grant = resolve));
  const requested: string[] = [];
  Object.defineProperty(navigator, 'locks', {
    configurable: true,
    value: {
      request: async (name: string, fn: () => Promise<unknown>) => {
        requested.push(name);
        await granted;
        return fn();
      },
    },
  });
  return {
    requested,
    grant,
    restore: () => {
      delete (navigator as { locks?: unknown }).locks;
    },
  };
}
