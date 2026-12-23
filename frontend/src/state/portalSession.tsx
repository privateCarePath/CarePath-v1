import { createContext, useCallback, useContext, useMemo, useState, type ReactNode } from 'react';
import { ApiError } from '../api/http';
import { portalApi, type PortalProfile } from '../api/portal';

// The patient's session: the in-memory token in ../api/portal.ts and the profile the home loaded.
// Nothing is stored in script-readable storage; a reload restores the session through the HttpOnly
// refresh cookie, once, when a portal page asks for it.

// Set while a sign-out has not reached the server. The cookie is still good then, so nothing may use
// it to sign back in: on a shared phone the next visitor would be the patient. Holds no secret.
const SIGNING_OUT = 'carepath.portal.signingOut';

function markSigningOut(on: boolean): void {
  try {
    if (on) localStorage.setItem(SIGNING_OUT, '1');
    else localStorage.removeItem(SIGNING_OUT);
  } catch {
    /* storage blocked: this page still remembers */
  }
}

function wasSigningOut(): boolean {
  try {
    return localStorage.getItem(SIGNING_OUT) !== null;
  } catch {
    return false;
  }
}

interface PortalSessionValue {
  signedIn: boolean;
  profile: PortalProfile | null;
  /** True until the refresh cookie has been tried, when there was no token at mount. */
  restoring: boolean;
  /** True when the last sign-out did not reach the server; {@link signOut} tries again. */
  signOutFailed: boolean;
  /** Tries the refresh cookie once, or finishes an earlier sign-out; later calls do nothing. */
  restore(): void;
  signIn(email: string, password: string, turnstile: string | undefined): Promise<void>;
  /** Uses a doctor's setup link, which also signs the patient in. */
  setUp(linkToken: string, email: string, password: string, turnstile: string | undefined): Promise<void>;
  /** Signs in from a doctor's link, which adds that clinic and keeps the others. */
  addClinic(linkToken: string, email: string, password: string, turnstile: string | undefined): Promise<void>;
  /** Runs a request; a 401 that a refresh could not fix signs the patient out, and is rethrown. */
  guard<T>(call: () => Promise<T>): Promise<T>;
  /** Loads the profile, guarded. */
  loadProfile(): Promise<void>;
  signOut(): void;
}

const Ctx = createContext<PortalSessionValue | null>(null);

export function PortalSessionProvider({ children }: { children: ReactNode }) {
  const [signedIn, setSignedIn] = useState(portalApi.hasSession);
  const [profile, setProfile] = useState<PortalProfile | null>(null);
  const [restoring, setRestoring] = useState(() => !portalApi.hasSession());
  const [tried, setTried] = useState(portalApi.hasSession);

  const [signOutFailed, setSignOutFailed] = useState(false);

  const settle = useCallback((open: boolean) => {
    // Whoever used this browser before is gone, and so is what was loaded for them.
    setProfile(null);
    setSignedIn(open);
    setTried(true);
    setRestoring(false);
  }, []);

  const signOut = useCallback(() => {
    markSigningOut(true);
    setProfile(null);
    setSignedIn(false);
    setTried(true);
    setRestoring(true); // until the server answers, so no sign-in can race the cookie being cleared
    void portalApi
      .logout()
      .then(
        () => {
          markSigningOut(false);
          setSignOutFailed(false);
        },
        () => setSignOutFailed(true),
      )
      .then(() => settle(false));
  }, [settle]);

  const restore = useCallback(() => {
    if (tried) return;
    if (wasSigningOut()) {
      signOut();
      return;
    }
    setTried(true);
    portalApi.refresh().then(settle, () => settle(false)); // offline: the sign-in opens, as without a cookie
  }, [tried, settle, signOut]);

  /** A new session replaced the old cookie, so an unfinished sign-out is over too. */
  const opened = useCallback(() => {
    markSigningOut(false);
    setSignOutFailed(false);
    settle(true);
  }, [settle]);

  const signIn = useCallback(
    async (email: string, password: string, turnstile: string | undefined) => {
      await portalApi.login(email, password, turnstile);
      opened();
    },
    [opened],
  );

  const setUp = useCallback(
    async (linkToken: string, email: string, password: string, turnstile: string | undefined) => {
      await portalApi.setup(linkToken, email, password, turnstile);
      opened();
    },
    [opened],
  );

  const addClinic = useCallback(
    async (linkToken: string, email: string, password: string, turnstile: string | undefined) => {
      await portalApi.addClinic(linkToken, email, password, turnstile);
      opened();
    },
    [opened],
  );

  const guard = useCallback(
    async <T,>(call: () => Promise<T>): Promise<T> => {
      try {
        return await call();
      } catch (err) {
        // No token left means the refresh was refused: the session is over. With one, the refresh only
        // failed for a moment, and the page offers a retry.
        if (err instanceof ApiError && err.status === 401 && !portalApi.hasSession()) settle(false);
        throw err;
      }
    },
    [settle],
  );

  const loadProfile = useCallback(async () => setProfile(await guard(() => portalApi.me())), [guard]);

  const value = useMemo(
    () => ({ signedIn, profile, restoring, signOutFailed, restore, signIn, setUp, addClinic, guard, loadProfile, signOut }),
    [signedIn, profile, restoring, signOutFailed, restore, signIn, setUp, addClinic, guard, loadProfile, signOut],
  );
  return <Ctx.Provider value={value}>{children}</Ctx.Provider>;
}

export function usePortalSession(): PortalSessionValue {
  const ctx = useContext(Ctx);
  if (!ctx) throw new Error('usePortalSession outside PortalSessionProvider');
  return ctx;
}
