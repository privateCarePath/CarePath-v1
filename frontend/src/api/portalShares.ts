// A patient shares their record with one doctor (D32), the patient's side: what a doctor's code asks,
// the answer, and the list with Stop. The code's token travels only in a body.

import type { Locale } from '../i18n/I18n';
import { request } from './http';
import { portalAuth as auth, type LinkedClinic } from './portal';

/** What the patient reads before they answer. Nothing has happened yet. */
export interface ShareOffer {
  doctorName: string;
  doctorSpecialty: string | null;
  clinic: string;
  /** The patient's other clinics. None: there is nothing to share. */
  clinics: LinkedClinic[];
  consent: { version: string; language: string; text: string };
  shareUntil: string;
  /** What the patient already shares with this doctor. A yes replaces it. */
  sharedNow: { clinics: string[]; until: string } | null;
  trial: boolean;
}

export interface PortalShare {
  id: number;
  doctorName: string;
  doctorSpecialty: string | null;
  clinic: string;
  clinics: string[];
  agreedAt: string;
  until: string;
  open: boolean;
  /** Why it is over; null while it is open. */
  ended: string | null;
  endedAt: string | null;
  /** How often the doctor opened it, and the newest times, newest first. */
  openings: { total: number; times: string[] };
}

type Raw = Record<string, unknown>;

const text = (value: unknown): string | null => (typeof value === 'string' ? value : null);

function toShare(r: Raw): PortalShare {
  return {
    id: r.id as number,
    doctorName: r.doctor_name as string,
    doctorSpecialty: text(r.doctor_specialty),
    clinic: r.clinic as string,
    clinics: r.clinics as string[],
    agreedAt: r.agreed_at as string,
    until: r.until as string,
    open: r.open === true,
    ended: text(r.ended),
    endedAt: text(r.ended_at),
    openings: r.openings as PortalShare['openings'],
  };
}

export const portalSharesApi = {
  /** Who asks. It can be asked again, in the other language for one. */
  async open(code: string, locale: Locale): Promise<ShareOffer> {
    const body = { token: code, language: locale.toUpperCase() };
    const r = await request<Raw>('POST', '/portal/record-shares/open', { ...auth, body });
    return {
      doctorName: r.doctor_name as string,
      doctorSpecialty: text(r.doctor_specialty),
      clinic: r.clinic as string,
      clinics: r.clinics as LinkedClinic[],
      consent: r.consent as ShareOffer['consent'],
      shareUntil: r.share_until as string,
      sharedNow: (r.shared_now as ShareOffer['sharedNow'] | undefined) ?? null,
      trial: r.trial === true,
    };
  },

  /** Exactly these clinics, and the text that was on the screen. */
  async agree(code: string, clinicIds: number[], consent: ShareOffer['consent']): Promise<PortalShare> {
    const body = { token: code, clinic_ids: clinicIds, consent_version: consent.version, language: consent.language };
    return toShare(await request<Raw>('POST', '/portal/record-shares/agree', { ...auth, body }));
  },

  async refuse(code: string): Promise<void> {
    await request('POST', '/portal/record-shares/refuse', { ...auth, body: { token: code } });
  },

  /** The open ones first, then the ended ones. */
  async list(): Promise<PortalShare[]> {
    return (await request<Raw[]>('GET', '/portal/record-shares', auth)).map(toShare);
  },

  /** Works at once, and again for one that had already ended. */
  async stop(id: number): Promise<void> {
    await request('POST', `/portal/record-shares/${id}/stop`, auth);
  },
};
