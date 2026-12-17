import { describe, expect, it } from 'vitest';
import { readClaims } from './jwt';

function b64url(text: string) {
  return btoa(text).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
}

describe('readClaims', () => {
  it('readClaims returns staff types from a token payload', () => {
    const token = `${b64url('{"alg":"HS256"}')}.${b64url('{"sub":"7","facility_id":3,"staff_types":["ADMIN","DOCTOR"]}')}.sig`;

    expect(readClaims(token)).toEqual({ sub: 7, facilityId: 3, staffTypes: ['ADMIN', 'DOCTOR'] });
  });

  it('keeps only known staff types', () => {
    const token = `h.${b64url('{"sub":"7","staff_types":["ADMIN","ROOT"]}')}.s`;

    expect(readClaims(token)?.staffTypes).toEqual(['ADMIN']);
  });

  it('readClaims returns null for garbage', () => {
    expect(readClaims('not-a-token')).toBeNull();
    expect(readClaims('a.%%%.c')).toBeNull();
    expect(readClaims(`a.${b64url('{"sub":"x"}')}.c`)).toBeNull();
  });
});
