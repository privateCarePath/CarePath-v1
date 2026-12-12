export type ItemType = 'SERVICE' | 'BED' | 'SURGERY' | 'DRUG';
export type VersionStatus = 'PENDING' | 'ACTIVE' | 'REJECTED';
export type PayerKind = 'INSURER' | 'COMPANY' | 'SYNDICATE' | 'OTHER';

export interface PriceLine { itemType: ItemType; itemKey: string; name: string; group: string; price: number | null }
export interface PriceVersion { id: string; versionNo: number; validFrom: string; status: VersionStatus; note: string | null; createdBy: string | null; createdAt: string; decidedBy: string | null }
export interface PriceListSummary { id: string; name: string; cash: boolean; active: boolean; current: PriceVersion | null; pending: PriceVersion | null }
export interface PriceListDetail { list: PriceListSummary; versions: PriceVersion[]; shownVersionId: string | null; lines: PriceLine[] }

export interface ItemRef { itemType: ItemType; itemKey: string }
export interface Contract {
  id: string; name: string; payerKind: PayerKind; priceListId: string; priceListName: string | null; coveragePercent: number; discountPercent: number;
  maxPerAdmission: number | null; validFrom: string; validTo: string | null; active: boolean; usableToday: boolean; note: string | null; exclusions: ItemRef[];
}
export interface Claim {
  id: string; contractId: string; contractName: string | null; admissionId: string; admissionNo: string | null; patientName: string | null;
  amount: number; status: 'OPEN' | 'SETTLED'; createdAt: string; settledAmount: number | null; settledAt: string | null; settledBy: string | null; reference: string | null;
}
export interface QuoteLine { serviceId: string; nameAr: string; price: number; contractDiscount: number; payer: number; patient: number; excluded: boolean }
export interface Quote { contractName: string | null; lines: QuoteLine[]; patientTotal: number; payerTotal: number }

export const PAYER_KIND_AR: Record<PayerKind, string> = { INSURER: 'شركة تأمين', COMPANY: 'شركة / جهة عمل', SYNDICATE: 'نقابة', OTHER: 'جهة تانية' };
export const GROUP_AR: Record<string, string> = { BED: 'الإقامة (الليلة)', LAB: 'تحاليل', RADIOLOGY: 'أشعة', PROCEDURE: 'إجراءات', SURGERY: 'عمليات', DRUG: 'أدوية (للوحدة)' };
export const GROUPS = ['BED', 'LAB', 'RADIOLOGY', 'PROCEDURE', 'SURGERY', 'DRUG'];

const DAY = new Intl.DateTimeFormat('ar-EG-u-nu-latn', { timeZone: 'Africa/Cairo', day: 'numeric', month: 'long', year: 'numeric' });

/** Start date of a price version; the opening cash prices have no real start date. */
export function startLabel(iso: string): string {
  const d = new Date(iso);
  return d.getUTCFullYear() < 2000 ? 'من البداية' : 'من ' + DAY.format(d);
}
