import type { Locale } from '../i18n/I18n';

// Dates read as "14 فبراير 2026" / "14 February 2026", with Western digits in both languages:
// that is what the design canvas shows, and it keeps dates easy to read out over the phone.

const formatters: Partial<Record<Locale, Intl.DateTimeFormat>> = {};

export function formatDate(iso: string | number, locale: Locale): string {
  const date = new Date(iso);
  if (Number.isNaN(date.getTime())) return '';
  formatters[locale] ??= new Intl.DateTimeFormat(locale === 'ar' ? 'ar-EG-u-nu-latn' : 'en-GB', {
    day: 'numeric',
    month: 'long',
    year: 'numeric',
    timeZone: 'Africa/Cairo',
  });
  return formatters[locale]!.format(date);
}

const weekdays: Partial<Record<Locale, Intl.DateTimeFormat>> = {};

/** "Tuesday 29 December", for a day near enough to need no year. */
export function formatDay(day: string, locale: Locale): string {
  const date = new Date(day);
  if (Number.isNaN(date.getTime())) return '';
  weekdays[locale] ??= new Intl.DateTimeFormat(locale === 'ar' ? 'ar-EG-u-nu-latn' : 'en-GB', {
    weekday: 'long',
    day: 'numeric',
    month: 'long',
    timeZone: 'UTC',
  });
  return weekdays[locale]!.format(date);
}

const timed: Partial<Record<Locale, Intl.DateTimeFormat>> = {};

/** The day and the Cairo time, on a 24-hour clock, for when the hour matters. */
export function formatDateTime(iso: string | number, locale: Locale): string {
  const date = new Date(iso);
  if (Number.isNaN(date.getTime())) return '';
  timed[locale] ??= new Intl.DateTimeFormat(locale === 'ar' ? 'ar-EG-u-nu-latn' : 'en-GB', {
    day: 'numeric',
    month: 'long',
    year: 'numeric',
    hour: '2-digit',
    minute: '2-digit',
    hourCycle: 'h23',
    timeZone: 'Africa/Cairo',
  });
  return timed[locale]!.format(date);
}

const clocks: Partial<Record<Locale, Intl.DateTimeFormat>> = {};

/** The Cairo time alone, on a 24-hour clock, for something that happened today. */
export function formatTime(at: string | number, locale: Locale): string {
  const date = new Date(at);
  if (Number.isNaN(date.getTime())) return '';
  clocks[locale] ??= new Intl.DateTimeFormat(locale === 'ar' ? 'ar-EG-u-nu-latn' : 'en-GB', {
    hour: '2-digit',
    minute: '2-digit',
    hourCycle: 'h23',
    timeZone: 'Africa/Cairo',
  });
  return clocks[locale]!.format(date);
}

/** Whole hours left until `iso`, rounded up; 0 once it has passed. */
export function hoursLeft(iso: string, now: number = Date.now()): number {
  const at = new Date(iso).getTime();
  if (Number.isNaN(at)) return 0;
  return Math.max(0, Math.ceil((at - now) / 3_600_000));
}
