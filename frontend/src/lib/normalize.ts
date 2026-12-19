// Identifier and form-field normalization (AUTH-CONTRACT §0).
// The client normalizes for the preview and for format checks only; the server normalizes again
// and is authoritative. Nothing here tells the user which identifier shape matched.

const ARABIC_INDIC_ZERO = 0x0660; // ٠ … ٩
const EXT_ARABIC_INDIC_ZERO = 0x06f0; // ۰ … ۹ (Persian/Urdu)

/** Maps Arabic-Indic and Extended Arabic-Indic digits to 0–9. Never strips them. */
export function toWesternDigits(value: string): string {
  let out = '';
  for (const ch of value) {
    const cp = ch.codePointAt(0)!;
    if (cp >= ARABIC_INDIC_ZERO && cp <= ARABIC_INDIC_ZERO + 9) out += String(cp - ARABIC_INDIC_ZERO);
    else if (cp >= EXT_ARABIC_INDIC_ZERO && cp <= EXT_ARABIC_INDIC_ZERO + 9) out += String(cp - EXT_ARABIC_INDIC_ZERO);
    else out += ch;
  }
  return out;
}

/** Login / recovery identifier: digits → Western, trim, strip spaces, `cp-` → `CP-`, `+20`/`0020` → `0`. */
export function normalizeIdentifier(raw: string): string {
  let v = toWesternDigits(raw).trim().replace(/\s+/g, '');
  if (/^cp-/i.test(v)) v = 'CP-' + v.slice(3).toUpperCase();
  if (v.startsWith('+20')) v = '0' + v.slice(3);
  else if (v.startsWith('0020')) v = '0' + v.slice(4);
  return v;
}

/**
 * The L1b preview line is shown only when normalization changed the input.
 * Returns the normalized value, or null when there is nothing to show.
 */
export function identifierPreview(raw: string): string | null {
  const normalized = normalizeIdentifier(raw);
  if (!normalized || normalized === raw.trim()) return null;
  return normalized;
}

/**
 * Phone and national ID: digits → Western, then drop spaces and dashes the user typed as
 * separators, and invisible format characters (direction marks a paste from Arabic text brings).
 */
export function normalizeDigitsField(raw: string): string {
  return toWesternDigits(raw).replace(/[\s\-\p{Cf}]/gu, '');
}

/** Ten or more digits anywhere: an ID or phone number, which must never go into a search URL. */
export function holdsLongNumber(raw: string): boolean {
  return (toWesternDigits(raw).match(/\d/g)?.length ?? 0) >= 10;
}

export function normalizePhone(raw: string): string {
  let v = normalizeDigitsField(raw);
  if (v.startsWith('+20')) v = '0' + v.slice(3);
  else if (v.startsWith('0020')) v = '0' + v.slice(4);
  return v;
}

export function normalizeEmail(raw: string): string {
  return toWesternDigits(raw).trim();
}

// ── Signup S1 format checks. Codes match the 422 contract; none of them ever means "already exists". ──

export type SignupFieldCode =
  | 'NID_LENGTH'
  | 'NID_DATE'
  | 'NID_CHECKSUM'
  | 'PHONE_NOT_MOBILE'
  | 'EMAIL_FORMAT'
  | 'PW_SHORT'
  | 'PW_WEAK';

export interface NidLengthError {
  code: 'NID_LENGTH';
  typed: number;
}

/**
 * National ID: 14 digits, century digit 2|3, a real YYMMDD that is not in the future.
 * The check digit is left to the server (NID_CHECKSUM): the legacy algorithm is advisory only.
 */
export function checkNationalId(raw: string, today = new Date()): SignupFieldCode | null {
  const v = normalizeDigitsField(raw);
  if (!/^\d{14}$/.test(v)) return 'NID_LENGTH';
  const century = v[0] === '2' ? 1900 : v[0] === '3' ? 2000 : null;
  if (century === null) return 'NID_DATE';
  const year = century + Number(v.slice(1, 3));
  const month = Number(v.slice(3, 5));
  const day = Number(v.slice(5, 7));
  if (month < 1 || month > 12) return 'NID_DATE';
  const daysInMonth = new Date(year, month, 0).getDate();
  if (day < 1 || day > daysInMonth) return 'NID_DATE';
  if (new Date(year, month - 1, day) > today) return 'NID_DATE';
  return null;
}

export function checkMobile(raw: string): SignupFieldCode | null {
  return /^01[0125]\d{8}$/.test(normalizePhone(raw)) ? null : 'PHONE_NOT_MOBILE';
}

export function checkEmail(raw: string): SignupFieldCode | null {
  const v = normalizeEmail(raw);
  if (!v) return null; // optional (Q-P2)
  return /^[^\s@]+@[^\s@]+\.[^\s@]{2,}$/.test(v) ? null : 'EMAIL_FORMAT';
}

export const PASSWORD_MIN = 8;

export function checkPassword(raw: string): SignupFieldCode | null {
  return raw.length >= PASSWORD_MIN ? null : 'PW_SHORT';
}

/** user_code spell-out line for S4: "CP-4K7T2M9" → ["C P", "4 K 7 T 2 M 9"]. */
export function spellUserCode(code: string): [string, string] {
  const [prefix, body = ''] = code.split('-');
  return [prefix.split('').join(' '), body.split('').join(' ')];
}

/** mm:ss for countdowns, always Western digits. */
export function formatCountdown(totalSeconds: number): string {
  const s = Math.max(0, Math.ceil(totalSeconds));
  return `${Math.floor(s / 60)}:${String(s % 60).padStart(2, '0')}`;
}
