import { createContext, useCallback, useContext, useMemo, useState, type ReactNode } from 'react';
import { ApiError } from '../api/http';
import { platformApi } from '../api/platform';

// The platform operator's session: the in-memory token in ../api/platform.ts, and the email they
// signed in with for the header. Nothing is stored: the platform realm has no refresh cookie, so a
// reload signs the operator out on purpose and the screens open /platform/login.

interface PlatformSessionValue {
  signedIn: boolean;
  email: string | null;
  signIn(email: string, password: string, turnstile: string | undefined): Promise<void>;
  signOut(): void;
  /** Runs a platform call; a 401 (the token ran out) signs the operator out and rethrows. */
  guard<T>(call: Promise<T>): Promise<T>;
}

const Ctx = createContext<PlatformSessionValue | null>(null);

export function PlatformSessionProvider({ children }: { children: ReactNode }) {
  const [signedIn, setSignedIn] = useState(platformApi.hasSession);
  const [email, setEmail] = useState<string | null>(null);

  const signOut = useCallback(() => {
    platformApi.signOut();
    setEmail(null);
    setSignedIn(false);
  }, []);

  const signIn = useCallback(async (address: string, password: string, turnstile: string | undefined) => {
    await platformApi.login(address, password, turnstile);
    setEmail(address);
    setSignedIn(true);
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

  const value = useMemo(() => ({ signedIn, email, signIn, signOut, guard }), [signedIn, email, signIn, signOut, guard]);
  return <Ctx.Provider value={value}>{children}</Ctx.Provider>;
}

export function usePlatformSession(): PlatformSessionValue {
  const ctx = useContext(Ctx);
  if (!ctx) throw new Error('usePlatformSession outside PlatformSessionProvider');
  return ctx;
}
