// Reads the claims the UI needs from an access token. Nothing here verifies the signature: the
// claims only decide which screens to show, and the backend checks every request on its own.

export const STAFF_TYPES = ['ADMIN', 'DOCTOR', 'NURSE', 'RECEPTIONIST'] as const;
export type StaffType = (typeof STAFF_TYPES)[number];

export interface TokenClaims {
  sub: number;
  facilityId?: number;
  staffTypes: StaffType[];
}

function decodeSegment(segment: string): unknown {
  const base64 = segment.replace(/-/g, '+').replace(/_/g, '/');
  const padded = base64 + '='.repeat((4 - (base64.length % 4)) % 4);
  const bytes = Uint8Array.from(atob(padded), (c) => c.charCodeAt(0));
  return JSON.parse(new TextDecoder().decode(bytes));
}

export function readClaims(token: string): TokenClaims | null {
  const parts = token.split('.');
  if (parts.length !== 3) return null;
  let payload: unknown;
  try {
    payload = decodeSegment(parts[1]);
  } catch {
    return null;
  }
  if (!payload || typeof payload !== 'object') return null;
  const p = payload as Record<string, unknown>;
  const sub = Number(p.sub);
  if (!Number.isInteger(sub) || sub <= 0) return null;
  const facilityId = typeof p.facility_id === 'number' ? p.facility_id : undefined;
  const raw = Array.isArray(p.staff_types) ? p.staff_types : [];
  const staffTypes = raw.filter((t): t is StaffType => (STAFF_TYPES as readonly unknown[]).includes(t));
  return { sub, ...(facilityId !== undefined ? { facilityId } : {}), staffTypes };
}
