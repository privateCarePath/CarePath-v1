import { describe, expect, it } from 'vitest';
import { formatDate, formatDateTime, hoursLeft } from './dates';

describe('dates', () => {
  it('formats a day as the design shows it, Western digits in both languages', () => {
    expect(formatDate('2026-02-14T10:00:00Z', 'en')).toBe('14 February 2026');
    expect(formatDate('2026-02-14T10:00:00Z', 'ar')).toBe('14 فبراير 2026');
  });

  it('uses Cairo time for the day', () => {
    expect(formatDate('2026-02-14T23:30:00Z', 'en')).toBe('15 February 2026');
  });

  it('gives the Cairo time on a 24-hour clock when the hour matters', () => {
    expect(formatDateTime('2026-12-26T12:30:00Z', 'en')).toBe('26 December 2026 at 14:30');
    expect(formatDateTime('2026-12-20T22:30:00Z', 'en')).toBe('21 December 2026 at 00:30');
    expect(formatDateTime('2026-12-26T12:30:00Z', 'ar')).toMatch(/^26 ديسمبر 2026 .*14:30$/);
    expect(formatDateTime('nonsense', 'en')).toBe('');
  });

  it('counts whole hours left, never below zero', () => {
    const now = Date.parse('2026-12-17T10:00:00Z');
    expect(hoursLeft('2026-12-17T12:30:00Z', now)).toBe(3);
    expect(hoursLeft('2026-12-17T09:00:00Z', now)).toBe(0);
    expect(hoursLeft('nonsense', now)).toBe(0);
  });
});
