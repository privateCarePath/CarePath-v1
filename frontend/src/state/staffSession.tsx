import { createContext, useCallback, useContext, useEffect, useMemo, useRef, useState, type ReactNode } from 'react';
import { clinicAdminApi, type ClinicStatus } from '../api/clinicAdmin';
import { licenceApi, type LicenceStatus } from '../api/licence';
import { reportsApi } from '../api/reports';
import { myAccountApi } from '../api/myAccount';
import { login, logout, staffAuth, type FacilitySearchResult, type StaffUser } from '../api/staff';
import { readClaims, type StaffType } from '../lib/jwt';

// The staff session (roadmap A9; legacy state/session.tsx), reduced to what the A2 backend gives:
// the sign-in response's user and the facility chosen on the form. Roles and the capability
// flags the legacy store derived arrive with the screens that use them.

/**
 * The facility chosen at sign-in, kept across reloads because no endpoint reads back "the clinic
 * I am signed in to". It is the four public fields the facility search returns: not a credential,
 * and it must never become one. The refresh token is in an HttpOnly cookie, never here.
 */
export const STAFF_FACILITY_KEY = 'carepath.staff.facility';

export interface StaffSession {
  facility: FacilitySearchResult;
  /** From the sign-in response. Unknown after a reload until a profile endpoint exists. */
  user: StaffUser | null;
}

interface StaffSessionValue {
  session: StaffSession | null;
  /**
   * True while a reload's refresh cookie is being tried and the clinic's status is read. `session` is
   * set between the two; until then `session === null` means "not known yet".
   */
  restoring: boolean;
  signIn(email: string, password: string, facility: FacilitySearchResult, turnstileToken: string | undefined): Promise<void>;
  signOut(): Promise<void>;
  /** Drops this tab's session without asking the server, when its cookie is known to be gone. */
  forgetSession(): void;
  /** The signed-in person's login id. */
  userId: number | null;
  /** From the access token's claims: they choose which screens to show, the backend decides access. */
  staffTypes: StaffType[];
  isAdmin: boolean;
  /** The signed-in person's name: from the sign-in response, or GET /users/{id} after a reload. */
  displayName: string | null;
  /** The clinic's review status, read once after sign-in and after a reload; null if unknown. */
  clinicStatus: ClinicStatus | null;
  /** The clinic is still waiting for review: only the Team page is open, patients are not. */
  clinicPending: boolean;
  /** Reads the status again: a pending clinic's pages call it so verification shows on the next click. */
  refreshClinicStatus(): Promise<void>;
  /** Patients' reports waiting for an answer, for administrators; null until it is read. */
  openReports: number | null;
  /** Reads that number again; if that fails, the last one stays. */
  refreshOpenReports(): Promise<void>;
  /** This person hasn't confirmed their email yet (SER-1); false while that isn't known. */
  emailToConfirm: boolean;
  /** It is confirmed now, here or on another device. */
  emailConfirmed(): void;
  /** Where a doctor's licence check stands; null for anyone else, and when it couldn't be read. */
  licence: LicenceStatus | null;
  /** Known, and not verified: the server refuses what only a doctor may write (LIC-1). */
  doctorBlocked: boolean;
  /** Reads it again; if that fails, the last one stays. */
  refreshLicence(): Promise<void>;
  /** My account has just read or sent it. */
  licenceIs(status: LicenceStatus): void;
}

function currentClaims() {
  const token = staffAuth.get();
  return token ? readClaims(token) : null;
}

/**
 * The last clinic signed in to on this device (disadvantage #6), so the sign-in page opens with it
 * already picked. Only its id, name and address, which the public clinic search already shows to
 * anyone; never a token, email or review status. Unlike {@link STAFF_FACILITY_KEY} it outlives
 * sign-out: that is the point of it.
 */
export const LAST_CLINIC_KEY = 'carepath.staff.lastClinic';

function rememberLastClinic(facility: FacilitySearchResult) {
  try {
    localStorage.setItem(LAST_CLINIC_KEY, JSON.stringify({ id: facility.id, name: facility.name, address: facility.address }));
  } catch {
    /* private mode: the next sign-in just starts with the search */
  }
}

/** The last clinic used here, or null when nothing (readable) is stored. No review status: it may be stale. */
export function recallLastClinic(): FacilitySearchResult | null {
  try {
    const raw = localStorage.getItem(LAST_CLINIC_KEY);
    const value: unknown = raw ? JSON.parse(raw) : null;
    if (!value || typeof value !== 'object') return null;
    const { id, name, address } = value as Record<string, unknown>;
    if (typeof id !== 'number' || typeof name !== 'string') return null;
    return { id, name, type: '', address: typeof address === 'string' ? address : null };
  } catch {
    return null;
  }
}

function rememberFacility(facility: FacilitySearchResult) {
  try {
    localStorage.setItem(STAFF_FACILITY_KEY, JSON.stringify(facility));
  } catch {
    /* private mode: the session still works, it just won't survive a reload */
  }
}

function recallFacility(): FacilitySearchResult | null {
  try {
    const raw = localStorage.getItem(STAFF_FACILITY_KEY);
    const value: unknown = raw ? JSON.parse(raw) : null;
    if (value && typeof value === 'object' && typeof (value as FacilitySearchResult).id === 'number'
        && typeof (value as FacilitySearchResult).name === 'string') {
      return value as FacilitySearchResult;
    }
  } catch {
    /* unreadable: treat as nothing remembered */
  }
  return null;
}

function forgetFacility() {
  try {
    localStorage.removeItem(STAFF_FACILITY_KEY);
  } catch {
    /* private mode */
  }
}

/** A failed read leaves the status unknown: the screens act as before, and the backend still decides. */
function loadClinicStatus(): Promise<ClinicStatus | null> {
  return clinicAdminApi.status().catch(() => null);
}

/** The same for the licence, which only a doctor has. */
function loadLicence(staffTypes: StaffType[]): Promise<LicenceStatus | null> {
  if (!staffTypes.includes('DOCTOR')) return Promise.resolve(null);
  return licenceApi.mine().then((mine) => mine.status, () => null);
}

const Ctx = createContext<StaffSessionValue | null>(null);

export function StaffSessionProvider({ children }: { children: ReactNode }) {
  const [remembered] = useState(recallFacility);
  const [session, setSession] = useState<StaffSession | null>(null);
  const [restoring, setRestoring] = useState(remembered !== null);
  const [staffTypes, setStaffTypes] = useState<StaffType[]>([]);
  const [displayName, setDisplayName] = useState<string | null>(null);
  const [clinicStatus, setClinicStatus] = useState<ClinicStatus | null>(null);

  const [openReports, setOpenReports] = useState<number | null>(null);
  /** The latest read of that number: an older one that answers late, or after sign-out, is dropped. */
  const latestRead = useRef(0);
  /** The reload being restored: raised by a sign-in or a sign-out, so what is still on its way is dropped. */
  const latestRestore = useRef(0);

  const [emailToConfirm, setEmailToConfirm] = useState(false);
  /** The latest read of that: one that answers after a sign-out, or after the code was typed, is dropped. */
  const latestProfile = useRef(0);

  const readEmailState = useCallback(() => {
    const read = ++latestProfile.current;
    myAccountApi
      .profile()
      .then((me) => {
        if (read === latestProfile.current) setEmailToConfirm(me.emailConfirmed === false);
      })
      // Unknown: no strip. My account reads it again.
      .catch(() => undefined);
  }, []);

  const emailConfirmed = useCallback(() => {
    latestProfile.current++;
    setEmailToConfirm(false);
  }, []);

  const [licence, setLicence] = useState<LicenceStatus | null>(null);
  /** The latest read of that: one that answers after a sign-out, or after a later send, is dropped. */
  const latestLicence = useRef(0);

  const refreshLicence = useCallback(async () => {
    const read = ++latestLicence.current;
    const status = await loadLicence(staffTypes);
    if (status && read === latestLicence.current) setLicence(status);
  }, [staffTypes]);

  const licenceIs = useCallback((status: LicenceStatus) => {
    latestLicence.current++;
    setLicence(status);
  }, []);

  // A reload drops the in-memory access token; the refresh cookie gets one chance to bring it back.
  useEffect(() => {
    if (!remembered) return;
    const attempt = ++latestRestore.current;
    const dropped = () => attempt !== latestRestore.current;
    void staffAuth.restore().then(async (ok) => {
      if (dropped()) return;
      if (ok) {
        const claims = currentClaims();
        const types = claims?.staffTypes ?? [];
        setStaffTypes(types);
        setSession({ facility: remembered, user: null });
        // Known before the first screen shows, so a pending clinic never flashes the Patients page,
        // nor an unchecked doctor the Record button.
        const [status, mine] = await Promise.all([loadClinicStatus(), loadLicence(types)]);
        if (dropped()) return;
        setClinicStatus(status);
        setLicence(mine);
        readEmailState();
        // The name is not in the token; read it back so the header can greet the person.
        if (claims) {
          clinicAdminApi
            .me(claims.sub)
            .then((me) => {
              if (!dropped()) setDisplayName(me.fullName);
            })
            .catch(() => undefined);
        }
      } else forgetFacility();
      setRestoring(false);
    });
    return () => {
      latestRestore.current++;
    };
  }, [remembered, readEmailState]);

  const signIn = useCallback<StaffSessionValue['signIn']>(async (email, password, facility, turnstileToken) => {
    const res = await login(email, password, facility.id, turnstileToken);
    latestRestore.current++;
    const types = currentClaims()?.staffTypes ?? [];
    latestLicence.current++;
    const [status, mine] = await Promise.all([loadClinicStatus(), loadLicence(types)]);
    rememberFacility(facility);
    rememberLastClinic(facility);
    setClinicStatus(status);
    setLicence(mine);
    setStaffTypes(types);
    setDisplayName(res.user.full_name);
    setSession({ facility, user: res.user });
    setRestoring(false);
    readEmailState();
  }, [readEmailState]);

  const refreshClinicStatus = useCallback(async () => {
    const status = await loadClinicStatus();
    if (status) setClinicStatus(status);
  }, []);

  const refreshOpenReports = useCallback(async () => {
    const read = ++latestRead.current;
    const n = await reportsApi.count().catch(() => null);
    if (n !== null && read === latestRead.current) setOpenReports(n);
  }, []);

  const reset = useCallback(() => {
    latestRestore.current++;
    setRestoring(false);
    setStaffTypes([]);
    setDisplayName(null);
    setClinicStatus(null);
    latestRead.current++;
    setOpenReports(null);
    latestProfile.current++;
    setEmailToConfirm(false);
    latestLicence.current++;
    setLicence(null);
    setSession(null);
  }, []);

  const signOut = useCallback(async () => {
    // After a refresh answered for another clinic, the remembered clinic is the other tab's.
    const otherTabsSession = staffAuth.signedInElsewhere();
    await logout();
    if (!otherTabsSession) forgetFacility();
    reset();
  }, [reset]);

  const forgetSession = useCallback(() => {
    staffAuth.clear();
    forgetFacility();
    reset();
  }, [reset]);

  const value = useMemo(
    () => ({
      session,
      restoring,
      signIn,
      signOut,
      forgetSession,
      userId: session ? (currentClaims()?.sub ?? null) : null,
      staffTypes,
      isAdmin: staffTypes.includes('ADMIN'),
      displayName,
      clinicStatus,
      clinicPending: clinicStatus?.status === 'PENDING',
      refreshClinicStatus,
      openReports,
      refreshOpenReports,
      emailToConfirm,
      emailConfirmed,
      licence,
      doctorBlocked: licence !== null && licence !== 'VERIFIED',
      refreshLicence,
      licenceIs,
    }),
    [session, restoring, signIn, signOut, forgetSession, staffTypes, displayName, clinicStatus, refreshClinicStatus, openReports, refreshOpenReports, emailToConfirm, emailConfirmed, licence, refreshLicence, licenceIs],
  );
  return <Ctx.Provider value={value}>{children}</Ctx.Provider>;
}

export function useStaffSession(): StaffSessionValue {
  const ctx = useContext(Ctx);
  if (!ctx) throw new Error('useStaffSession outside StaffSessionProvider');
  return ctx;
}
