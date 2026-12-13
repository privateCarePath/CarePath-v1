export interface DrugItem { id: string; code: string; name: string; form: string; strength: string; onHand: number }
export interface Batch { id: string; batchNo: string; expiryDate: string; quantity: number; receivedQty: number; supplier: string | null; receivedAt: string; expired: boolean }
export interface StockRow {
  drugId: string; code: string; name: string; form: string; strength: string; onHand: number; expired: number; nearestExpiry: string | null;
  reorderLevel: number; short_: boolean; batches: Batch[];
}
export interface ProposalLine { prescriptionId: string; drugId: string; drugName: string; dose: string; frequency: string; suggested: number; onWard: number; onHand: number }
export interface Proposal { open: boolean; lines: ProposalLine[]; notInPharmacy: string[] }
export type RequestStatus = 'NEW' | 'DISPENSED' | 'CANCELLED';
export interface RequestRow { id: string; requestedAt: string; wardName: string | null; bedCode: string | null; patientName: string | null; admissionId: string; items: number; status: RequestStatus; requestedBy: string | null }
export interface RequestLine {
  id: string; prescriptionId: string; drugId: string; drugName: string; dose: string | null; frequency: string | null; requested: number; dispensed: number;
  returned: number; onHand: number; unitPrice: number; amount: number; patientAmount: number;
}
export interface RequestDetail {
  request: RequestRow; note: string | null; contractName: string | null; dispensedBy: string | null; dispensedAt: string | null; lines: RequestLine[];
  total: number; patientTotal: number;
}
export interface ReturnRow { id: string; lineId: string; drugName: string; quantity: number; reason: string | null; status: string; requestedBy: string | null; requestedAt: string; patientName: string | null; wardName: string | null; bedCode: string | null }
export interface DispensedLine { lineId: string; drugName: string; dispensedAt: string; dispensed: number; returned: number; pendingReturn: number; canReturn: number }

export const REQUEST_STATUS_AR: Record<RequestStatus, string> = { NEW: 'جديد', DISPENSED: 'اتصرف', CANCELLED: 'اتلغى' };
