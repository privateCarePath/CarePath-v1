import { createContext, useCallback, useContext, useMemo, useState, type ReactNode } from 'react';
import { ApiError } from '../api/http';
import { platformApi } from '../api/platform';

// The platform operator's session: the in-memory token in ../api/platform.ts, and the email they
// signed in with for the header. Nothing is stored in script-readable storage. Since disadvantage #6
// a reload restores the session through the HttpOnly refresh cookie: the platform screens call
// restore() once, and show a loading state until it has answered.

interface PlatformSessionValue {
  signedIn: boolean;
  email: string | null;
  /** True until the refresh cookie has been tried, when there was no token at mount. */
  restoring: boolean;
  /** Tries the refresh cookie once; later calls do nothing. */
  restore(): void;
  signIn(email: string, password: string, turnstile: string | undefined): Promise<void>;
  signOut(): void;
  /** Runs a platform call; a 401 that a refresh could not fix signs the operator out and rethrows. */
  guard<T>(call: Promise<T>): Promise<T>;
}

const Ctx = createContext<PlatformSessionValue | null>(null);

export function PlatformSessionProvider({ children }: { children: ReactNode }) {
  const [signedIn, setSignedIn] = useState(platformApi.hasSession);
  const [email, setEmail] = useState<string | null>(null);
  const [restoring, setRestoring] = useState(() => !platformApi.hasSession());
  const [tried, setTried] = useState(() => platformApi.hasSession());

  const restore = useCallback(() => {
    if (tried) return;
    setTried(true);
    platformApi
      .refresh()
      .then((session) => {
        if (session) {
          setEmail(session.email);
          setSignedIn(true);
        }
      })
      .catch(() => {
        /* offline or a server error: the sign-in opens, as it would without a cookie */
      })
      .finally(() => setRestoring(false));
  }, [tried]);

  const signOut = useCallback(() => {
    void platformApi.logout();
    setEmail(null);
    setSignedIn(false);
    setTried(true);
    setRestoring(false);
  }, []);

  const signIn = useCallback(async (address: string, password: string, turnstile: string | undefined) => {
    await platformApi.login(address, password, turnstile);
    setEmail(address);
    setSignedIn(true);
    setTried(true);
    setRestoring(false);
  }, []);

  const guard = useCallback(
    async <T,>(call: Promise<T>): Promise<T> => {
      try {
        return await call;
      } catch (err) {
        if (err instanceof ApiError && err.status === 401) signOut();
        throw err;
      }
    },
    [signOut],
  );

  const value = useMemo(
    () => ({ signedIn, email, restoring, restore, signIn, signOut, guard }),
    [signedIn, email, restoring, restore, signIn, signOut, guard],
  );
  return <Ctx.Provider value={value}>{children}</Ctx.Provider>;
}

export function usePlatformSession(): PlatformSessionValue {
  const ctx = useContext(Ctx);
  if (!ctx) throw new Error('usePlatformSession outside PlatformSessionProvider');
  return ctx;
}
