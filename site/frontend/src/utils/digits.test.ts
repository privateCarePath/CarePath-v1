import { describe, expect, it } from 'vitest';
import { toLatinDigits } from './digits';

describe('toLatinDigits', () => {
  it('converts Arabic-Indic and Persian digits', () => {
    expect(toLatinDigits('٠١٠١٢٣٤٥٦٧٨')).toBe('01012345678');
    expect(toLatinDigits('سرير ۲۰۳')).toBe('سرير 203');
  });
});
