import { createContext, useCallback, useContext, useMemo, useState, type ReactNode } from 'react';
import { ApiError } from '../api/http';
import { portalApi, type PortalProfile } from '../api/portal';

// The patient's session: the in-memory token in ../api/portal.ts and the profile the home loaded.
// Nothing is stored in script-readable storage; a reload restores the session through the HttpOnly
// refresh cookie, once, when a portal page asks for it.

interface PortalSessionValue {
  signedIn: boolean;
  profile: PortalProfile | null;
  /** True until the refresh cookie has been tried, when there was no token at mount. */
  restoring: boolean;
  /** Tries the refresh cookie once; later calls do nothing. */
  restore(): void;
  signIn(email: string, password: string, turnstile: string | undefined): Promise<void>;
  /** Uses a desk's setup link, which also signs the patient in. */
  setUp(linkToken: string, email: string, password: string, turnstile: string | undefined): Promise<void>;
  /** Loads the profile; a 401 that a refresh could not fix signs the patient out. */
  loadProfile(): Promise<void>;
  signOut(): void;
}

const Ctx = createContext<PortalSessionValue | null>(null);

export function PortalSessionProvider({ children }: { children: ReactNode }) {
  const [signedIn, setSignedIn] = useState(portalApi.hasSession);
  const [profile, setProfile] = useState<PortalProfile | null>(null);
  const [restoring, setRestoring] = useState(() => !portalApi.hasSession());
  const [tried, setTried] = useState(portalApi.hasSession);

  const settle = useCallback((open: boolean) => {
    // Whoever used this browser before is gone, and so is what was loaded for them.
    setProfile(null);
    setSignedIn(open);
    setTried(true);
    setRestoring(false);
  }, []);

  const restore = useCallback(() => {
    if (tried) return;
    setTried(true);
    portalApi.refresh().then(settle, () => settle(false)); // offline: the sign-in opens, as without a cookie
  }, [tried, settle]);

  const signIn = useCallback(
    async (email: string, password: string, turnstile: string | undefined) => {
      await portalApi.login(email, password, turnstile);
      settle(true);
    },
    [settle],
  );

  const setUp = useCallback(
    async (linkToken: string, email: string, password: string, turnstile: string | undefined) => {
      await portalApi.setup(linkToken, email, password, turnstile);
      settle(true);
    },
    [settle],
  );

  const signOut = useCallback(() => {
    void portalApi.logout();
    settle(false);
  }, [settle]);

  const loadProfile = useCallback(async () => {
    try {
      setProfile(await portalApi.me());
    } catch (err) {
      if (err instanceof ApiError && err.status === 401) signOut();
      throw err;
    }
  }, [signOut]);

  const value = useMemo(
    () => ({ signedIn, profile, restoring, restore, signIn, setUp, loadProfile, signOut }),
    [signedIn, profile, restoring, restore, signIn, setUp, loadProfile, signOut],
  );
  return <Ctx.Provider value={value}>{children}</Ctx.Provider>;
}

export function usePortalSession(): PortalSessionValue {
  const ctx = useContext(Ctx);
  if (!ctx) throw new Error('usePortalSession outside PortalSessionProvider');
  return ctx;
}
