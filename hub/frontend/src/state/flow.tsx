import { createContext, useCallback, useContext, useEffect, useMemo, useRef, useState, type ReactNode } from 'react';
import { useNavigate } from 'react-router-dom';
import type { SignupStartRequest } from '../api';

// Short-lived auth tokens live in memory only: never in the URL, localStorage or sessionStorage.
// A reload drops them and the guarded screens send the user back to the start of their flow.

export interface FlowState {
  /** L1 → L2: scoped pre-auth token (≤10 min). */
  preAuthToken?: string;
  /** L1d/L4: seconds left on the lock and when it was read, for the client-side countdown. */
  lock?: { retryAfter: number; at: number };
  /** Name of the facility being opened (L2b). */
  openingFacility?: string;

  /** Normalized identifier from R1, for resend. */
  resetIdentifier?: string;
  resetId?: string;
  resendAfter?: { seconds: number; at: number };
  resetToken?: string;

  /** S1 values as typed, to refill the form after "edit". */
  signupDraft?: { national_id: string; phone: string; email: string; password: string };
  /** The normalized body sent to /signup/start, reused for resend. */
  signupRequest?: SignupStartRequest;
  signupId?: string;
  signupToken?: string;
  consentVersion?: string;
  userCode?: string;
}

interface FlowValue {
  flow: FlowState;
  update(patch: Partial<FlowState>): void;
  reset(): void;
}

const FlowContext = createContext<FlowValue | null>(null);

export function FlowProvider({ children, initial = {} }: { children: ReactNode; initial?: FlowState }) {
  const [flow, setFlow] = useState<FlowState>(initial);
  // update/reset keep one identity for the provider's lifetime, so effects can depend on them.
  const update = useCallback((patch: Partial<FlowState>) => setFlow((prev) => ({ ...prev, ...patch })), []);
  const reset = useCallback(() => setFlow({}), []);
  const value = useMemo<FlowValue>(() => ({ flow, update, reset }), [flow, update, reset]);
  return <FlowContext.Provider value={value}>{children}</FlowContext.Provider>;
}

export function useFlow(): FlowValue {
  const ctx = useContext(FlowContext);
  if (!ctx) throw new Error('useFlow outside FlowProvider');
  return ctx;
}

/**
 * Clears spent values when the next screen mounts. Clearing them before navigating would let the
 * previous screen's guard redirect first, because router navigations run as transitions.
 */
export function useConsume(keys: (keyof FlowState)[]) {
  const { update } = useFlow();
  const once = useRef(keys);
  useEffect(() => {
    update(Object.fromEntries(once.current.map((k) => [k, undefined])) as Partial<FlowState>);
  }, [update]);
}

/** Leaves the flow: the sign-in screen resets the in-memory state when it mounts. */
export function useSignOut() {
  const navigate = useNavigate();
  return () => navigate('/login', { replace: true, state: { signedOut: true } });
}
