/**
 * The one-time token of an invitation or setup link. It travels in the URL fragment
 * ({APP_BASE_URL}/…#token=…, D14), which is never sent to a server, so it stays out of logs.
 */
export function readLinkToken(hash: string): string | null {
  const token = new URLSearchParams(hash.startsWith('#') ? hash.slice(1) : hash).get('token')?.trim();
  return token ? token : null;
}

/** bcrypt reads at most 72 bytes; the backend refuses longer (BcryptPassword). */
export const MAX_PASSWORD_BYTES = 72;

export function passwordTooLong(password: string): boolean {
  return new TextEncoder().encode(password).length > MAX_PASSWORD_BYTES;
}
