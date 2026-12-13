export type SurgeryStatus = 'SCHEDULED' | 'IN_PROGRESS' | 'DONE' | 'POSTPONED';
export interface Room { id: string; name: string }
export interface Procedure { id: string; code: string; nameAr: string; defaultMinutes: number }
export interface Surgery {
  id: string; admissionId: string; admissionNo: string | null; patientName: string | null; patientMrn: string | null; bedCode: string | null; wardName: string | null;
  procedure: Procedure | null; room: Room | null; surgeon: string; anesthetist: string | null; startsAt: string; endsAt: string; status: SurgeryStatus;
  surgeryConsent: boolean; anesthesiaConsent: boolean; bookedBy: string | null; startedAt: string | null; finishedAt: string | null;
  postponeReason: string | null; postponedBy: string | null; postponedAt: string | null; rescheduledTo: string | null; hasReport: boolean;
}
export interface SurgeryReport { id: string; versionNo: number; preDiagnosis: string; postDiagnosis: string; steps: string; complications: string | null; signedBy: string; signedAt: string }
export interface SurgeryDetail { surgery: Surgery; reports: SurgeryReport[] }

export const SURGERY_STATUS_AR: Record<SurgeryStatus, string> = { SCHEDULED: 'مجدولة', IN_PROGRESS: 'شغالة', DONE: 'اتعملت', POSTPONED: 'اتأجلت' };
export const DURATIONS: [number, string][] = [[30, '30 دقيقة'], [45, '45 دقيقة'], [60, 'ساعة'], [90, 'ساعة ونص'], [120, 'ساعتين'], [180, '3 ساعات'], [240, '4 ساعات']];

const HM = new Intl.DateTimeFormat('en-GB', { timeZone: 'Africa/Cairo', hour: '2-digit', minute: '2-digit', hourCycle: 'h23' });
const DM = new Intl.DateTimeFormat('en-GB', { timeZone: 'Africa/Cairo', day: '2-digit', month: '2-digit' });
export const hm = (iso: string) => HM.format(new Date(iso));
export const dm = (iso: string) => DM.format(new Date(iso));
