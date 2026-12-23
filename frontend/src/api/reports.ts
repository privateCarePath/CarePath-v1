// Patients' reports about their visits, for the clinic's administrator: list and count them, and
// withdraw a reported visit. No clinical text and no patient name: a report carries the file number.

import { request } from './http';
import { staffAuth } from './staff';
import { toAnswer, type DisputeAnswer, type DisputeReason } from './visits';

export interface Report {
  /** The report's own id: a visit can have two, when a wrong link to another patient was undone. */
  id: number;
  /** The reported version, which a reply names. */
  visitId: number;
  fileNo: number;
  visitDatetime: string;
  /** Set when the reported version is a correction: when it was written. */
  correctedAt: string | null;
  doctorName: string | null;
  reason: DisputeReason;
  detail: string | null;
  reportedAt: string;
  answered: boolean;
  /** Set when the reported version was withdrawn. */
  withdrawnAt: string | null;
  answers: DisputeAnswer[];
  /** Another patient wrote it, while the file was linked to theirs by mistake. It takes no action. */
  linkUndone: boolean;
}

export interface ReportPage {
  items: Report[];
  /** Where the next page starts; null on the last one. */
  nextCursor: string | null;
}

type Raw = Record<string, unknown>;

const auth = { token: staffAuth.get, refresh: staffAuth.restore };

function toReport(r: Raw): Report {
  return {
    id: r.id as number,
    visitId: r.visit_id as number,
    fileNo: r.file_no as number,
    visitDatetime: r.visit_datetime as string,
    correctedAt: (r.corrected_at as string | undefined) ?? null,
    doctorName: (r.doctor_name as string | undefined) ?? null,
    reason: r.reason as DisputeReason,
    detail: (r.detail as string | undefined) ?? null,
    reportedAt: r.reported_at as string,
    answered: r.answered === true,
    withdrawnAt: (r.withdrawn_at as string | undefined) ?? null,
    answers: (r.answers as Raw[]).map(toAnswer),
    linkUndone: r.link_undone === true,
  };
}

export const reportsApi = {
  /** A page of reports, newest first: the unanswered ones, or all. */
  async list({ unanswered, cursor }: { unanswered: boolean; cursor?: string }): Promise<ReportPage> {
    const after = cursor ? `&cursor=${encodeURIComponent(cursor)}` : '';
    const page = await request<Raw>('GET', `/clinic/disputes?unanswered=${unanswered}${after}`, auth);
    return {
      items: (page.items as Raw[]).map(toReport),
      nextCursor: (page.next_cursor as string | undefined) ?? null,
    };
  },

  /** Withdraws the visit of a report, with all its corrections. Final. */
  async withdraw(visitId: number, reason: string): Promise<void> {
    await request<void>('POST', `/visits/${encodeURIComponent(visitId)}/dispute/withdraw`, { ...auth, body: { reason } });
  },

  /** How many reports wait for an answer. */
  async count(): Promise<number> {
    return (await request<{ unanswered: number }>('GET', '/clinic/disputes/count', auth)).unanswered;
  },
};
