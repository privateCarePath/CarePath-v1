// Who opened or changed a patient's file, for the clinic's administrator. A file is named by its
// number, and nothing here names the patient or says what is in the file.

import { request } from './http';
import { staffAuth } from './staff';

export interface AccessLine {
  at: string;
  /** The patient did it, in the portal. */
  byPatient: boolean;
  /** The staff member's name; null when it isn't known, and for the patient. */
  name: string | null;
  /** The jobs held at that time, as the server names them. */
  roles: string[];
  /** What was done, as the server names it. */
  action: string;
}

export interface FileLog {
  fileNo: number;
  /** The number of the main file this one is linked to. */
  linkedTo: number | null;
  /** The numbers of the files linked to this one. */
  linkedFiles: number[];
  items: AccessLine[];
  /** Where the next page starts; null on the last one. */
  nextCursor: string | null;
}

type Raw = Record<string, unknown>;

const auth = { token: staffAuth.get, refresh: staffAuth.restore };

function toLine(r: Raw): AccessLine {
  return {
    at: r.at as string,
    byPatient: r.actor_type === 'PATIENT',
    name: (r.actor_name as string | undefined) ?? null,
    roles: ((r.actor_staff_types as string | undefined) ?? '').split(',').filter(Boolean),
    action: r.action as string,
  };
}

export const accessLogApi = {
  /**
   * A page of one file's log, newest first: what staff opened or changed, or everything. With `day`
   * (YYYY-MM-DD), that day and earlier.
   */
  async page(ask: { fileNo: number; day?: string; everything: boolean; cursor?: string }): Promise<FileLog> {
    const params = new URLSearchParams({ file_no: String(ask.fileNo) });
    if (ask.day) params.set('day', ask.day);
    params.set('everything', String(ask.everything));
    if (ask.cursor) params.set('cursor', ask.cursor);
    const page = await request<Raw>('GET', `/clinic/access-log?${params}`, auth);
    return {
      fileNo: page.file_no as number,
      linkedTo: (page.linked_to as number | undefined) ?? null,
      linkedFiles: page.linked_files as number[],
      items: (page.items as Raw[]).map(toLine),
      nextCursor: (page.next_cursor as string | undefined) ?? null,
    };
  },
};
