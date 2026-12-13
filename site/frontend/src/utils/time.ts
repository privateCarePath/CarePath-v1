const time = new Intl.DateTimeFormat('ar-EG-u-nu-latn', { hour: 'numeric', minute: '2-digit', timeZone: 'Africa/Cairo' });
const day = new Intl.DateTimeFormat('en-CA', { timeZone: 'Africa/Cairo' });

export function formatTime(iso: string | null | undefined): string {
  return iso ? time.format(new Date(iso)) : '';
}

/** Today's date in Cairo as YYYY-MM-DD. */
export function todayCairo(): string {
  return day.format(new Date());
}
