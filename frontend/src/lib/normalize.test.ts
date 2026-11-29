import {
  checkEmail,
  checkMobile,
  checkNationalId,
  checkPassword,
  formatCountdown,
  identifierPreview,
  normalizeIdentifier,
  normalizePhone,
  spellUserCode,
  toWesternDigits,
} from './normalize';

describe('toWesternDigits', () => {
  it('maps Arabic-Indic and Extended Arabic-Indic digits instead of stripping them', () => {
    expect(toWesternDigits('٠١٢٣٤٥٦٧٨٩')).toBe('0123456789');
    expect(toWesternDigits('۰۱۲۳۴۵۶۷۸۹')).toBe('0123456789');
    expect(toWesternDigits('CP-٤K7')).toBe('CP-4K7');
  });
});

describe('normalizeIdentifier', () => {
  it.each([
    ['٠١٠١٢٣٤٥٦٧٨', '01012345678'],
    [' 010 1234 5678 ', '01012345678'],
    ['+201012345678', '01012345678'],
    ['00201012345678', '01012345678'],
    ['cp-4k7t2mw', 'CP-4K7T2MW'],
    ['mona.h@gmail.com', 'mona.h@gmail.com'],
    ['m.hassan', 'm.hassan'],
  ])('%s → %s', (raw, expected) => {
    expect(normalizeIdentifier(raw)).toBe(expected);
  });
});

describe('identifierPreview (L1b)', () => {
  it('shows only when normalization changed the input', () => {
    expect(identifierPreview('٠١٠١٢٣٤٥٦٧٨')).toBe('01012345678');
    expect(identifierPreview('01012345678')).toBeNull();
    expect(identifierPreview('m.hassan')).toBeNull();
    expect(identifierPreview('')).toBeNull();
  });
});

describe('signup format checks', () => {
  const today = new Date(2026, 10, 29);

  it('national ID: length, century, real date, not in the future', () => {
    expect(checkNationalId('29803150123456', today)).toBeNull();
    expect(checkNationalId('٢٩٨٠٣١٥٠١٢٣٤٥٦', today)).toBeNull();
    expect(checkNationalId('2980315012345', today)).toBe('NID_LENGTH');
    expect(checkNationalId('19803150123456', today)).toBe('NID_DATE');
    expect(checkNationalId('29802300123456', today)).toBe('NID_DATE'); // 30 Feb
    expect(checkNationalId('32712010123456', today)).toBe('NID_DATE'); // Dec 2027
  });

  it('mobile must be an Egyptian mobile shape', () => {
    expect(checkMobile('01012345678')).toBeNull();
    expect(checkMobile('+20 101 234 5678')).toBeNull();
    expect(checkMobile('0221234567')).toBe('PHONE_NOT_MOBILE');
    expect(normalizePhone('٠١٠١٢٣٤٥٦٧٨')).toBe('01012345678');
  });

  it('email is optional but must be complete when given', () => {
    expect(checkEmail('')).toBeNull();
    expect(checkEmail('mona.h@gmail.com')).toBeNull();
    expect(checkEmail('mona.h@gmail')).toBe('EMAIL_FORMAT');
  });

  it('password needs 8 characters', () => {
    expect(checkPassword('1234567')).toBe('PW_SHORT');
    expect(checkPassword('12345678')).toBeNull();
  });
});

describe('display helpers', () => {
  it('formats countdowns in Western digits', () => {
    expect(formatCountdown(872)).toBe('14:32');
    expect(formatCountdown(52)).toBe('0:52');
    expect(formatCountdown(-3)).toBe('0:00');
  });

  it('spells the user code for reading aloud', () => {
    expect(spellUserCode('CP-4K7T2MW')).toEqual(['C P', '4 K 7 T 2 M W']);
  });
});
