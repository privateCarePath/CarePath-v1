import type { Patient, PayerType } from './types';

export type ChargeKind = 'BED_DAY' | 'ORDER' | 'SURGERY' | 'DRUG' | 'MANUAL';
export type PaymentType = 'DEPOSIT' | 'PAYMENT' | 'REFUND';
export type PaymentMethod = 'CASH' | 'CARD' | 'INSTAPAY' | 'WALLET' | 'BANK_TRANSFER' | 'CHEQUE';
export type DiscountKind = 'PERCENT' | 'AMOUNT';
export type DiscountStatus = 'PENDING' | 'APPROVED' | 'REJECTED';
export type DischargeType = 'HOME' | 'TRANSFER_OUT' | 'AGAINST_ADVICE' | 'DECEASED';

export interface Charge {
  id: string | null; kind: ChargeKind; description: string; quantity: number; unitPrice: number; amount: number;
  contractDiscount: number; payerAmount: number; patientAmount: number; chargedAt: string | null;
  chargedBy: string | null; voided: boolean; voidReason: string | null; estimated: boolean;
}
export interface Discount {
  id: string; kind: DiscountKind; value: number; amount: number; reason: string; status: DiscountStatus; requestedBy: string | null;
  requestedAt: string; decidedBy: string | null; admissionId: string; patientName: string | null;
}
export interface Payment {
  id: string; receiptNo: string; type: PaymentType; method: PaymentMethod; amount: number; reference: string | null; note: string | null;
  receivedBy: string | null; receivedAt: string; voided: boolean; voidReason: string | null; admissionId: string; patientName: string | null;
}
export interface Totals { gross: number; contractDiscount: number; payer: number; discount: number; net: number; paid: number; balance: number }
export interface Account {
  admissionId: string; admissionNo: string; patient: Patient | null; bedCode: string | null; wardName: string | null; payerType: PayerType;
  contractName: string | null; status: 'ACTIVE' | 'DISCHARGED' | 'CANCELLED'; admittedAt: string; endedAt: string | null;
  charges: Charge[]; discounts: Discount[]; payments: Payment[]; totals: Totals;
}
export interface AccountRow {
  admissionId: string; admissionNo: string; patientName: string | null; patientMrn: string | null; bedCode: string | null; payerType: PayerType;
  contractName: string | null;
  status: 'ACTIVE' | 'DISCHARGED' | 'CANCELLED'; admittedAt: string; totals: Totals; pendingDiscount: boolean;
}
export interface CashierDay { date: string; byMethod: Partial<Record<PaymentMethod, number>>; received: number; refunded: number; net: number; payments: Payment[] }
export interface ChecklistItem { key: string; label: string; done: boolean; blocking: boolean; detail: string | null }
export interface DischargeOrder { type: DischargeType; summary: string; followUp: string | null; orderedBy: string | null; orderedAt: string; dischargedBy: string | null; dischargedAt: string | null }
export interface Checklist { admissionId: string; status: 'ACTIVE' | 'DISCHARGED' | 'CANCELLED'; order: DischargeOrder | null; items: ChecklistItem[]; ready: boolean; totals: Totals }

export const PAYMENT_TYPE_AR: Record<PaymentType, string> = { DEPOSIT: 'تأمين / مقدم', PAYMENT: 'سداد', REFUND: 'مرتجع' };
export const METHOD_AR: Record<PaymentMethod, string> = {
  CASH: 'كاش', CARD: 'فيزا / كارت', INSTAPAY: 'إنستاباي', WALLET: 'محفظة موبايل', BANK_TRANSFER: 'تحويل بنكي', CHEQUE: 'شيك',
};
export const KIND_AR: Record<ChargeKind, string> = { BED_DAY: 'الإقامة', ORDER: 'تحاليل وأشعة وإجراءات', SURGERY: 'العمليات', DRUG: 'الأدوية', MANUAL: 'بنود تانية' };
export const DISCHARGE_AR: Record<DischargeType, string> = {
  HOME: 'خروج للبيت (تحسن)', TRANSFER_OUT: 'تحويل لمستشفى تانية', AGAINST_ADVICE: 'خروج على مسئولية المريض', DECEASED: 'وفاة',
};

const egp = new Intl.NumberFormat('ar-EG-u-nu-latn', { minimumFractionDigits: 2, maximumFractionDigits: 2 });
/** 1,500.00 ج.م (Latin digits so amounts match receipts and bank slips). */
export function money(v: number | string | null | undefined): string {
  return egp.format(Number(v ?? 0)) + ' ج.م';
}
