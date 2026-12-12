export type ServiceCategory = 'LAB' | 'RADIOLOGY' | 'PROCEDURE';
export type OrderPriority = 'ROUTINE' | 'URGENT' | 'STAT';
export type OrderStatus = 'ORDERED' | 'COLLECTED' | 'RESULTED' | 'FINAL' | 'CANCELLED';
export type ResultFlag = 'NORMAL' | 'LOW' | 'HIGH';
export type DrugRoute = 'ORAL' | 'IV' | 'IM' | 'SC' | 'INHALED' | 'TOPICAL' | 'RECTAL' | 'OTHER';

export interface ServiceParameter { id: string; name: string; unit: string | null; refLow: number | null; refHigh: number | null }
export interface ServiceItem {
  id: string; code: string; nameAr: string; nameEn: string | null; category: ServiceCategory; specimen: string | null;
  price?: number; parameters: ServiceParameter[];
}
export interface ResultValue { name: string; value: string; unit: string | null; refLow: number | null; refHigh: number | null; flag: ResultFlag | null }
export interface Order {
  id: string; admissionId: string; patientName: string | null; patientMrn: string | null; bedCode: string | null; wardName: string | null;
  service: { id: string; code: string; nameAr: string; category: ServiceCategory; specimen: string | null } | null;
  priority: OrderPriority; note: string | null; status: OrderStatus; orderedAt: string; orderedBy: string | null;
  collectedAt: string | null; resultedAt: string | null; resultedBy: string | null; approvedAt: string | null; approvedBy: string | null;
  critical: boolean; comment: string | null; results: ResultValue[]; acknowledgedAt: string | null; cancelReason: string | null;
}
export interface RoundNote { id: string; note: string; plan: string | null; author: string | null; createdAt: string }
export interface Prescription {
  id: string; drugId: string | null; drugName: string; dose: string; route: DrugRoute; frequencyCode: import('./nursing').FrequencyCode; frequency: string | null;
  durationDays: number | null; instructions: string | null;
  status: 'ACTIVE' | 'STOPPED'; prescribedBy: string | null; prescribedAt: string; stoppedBy: string | null; stoppedAt: string | null;
  stopReason: string | null;
}

export const CATEGORY_AR: Record<ServiceCategory, string> = { LAB: 'تحاليل', RADIOLOGY: 'أشعة', PROCEDURE: 'إجراءات' };
export const PRIORITY_AR: Record<OrderPriority, string> = { ROUTINE: 'عادي', URGENT: 'عاجل', STAT: 'فوري' };
export const STATUS_AR: Record<OrderStatus, string> = {
  ORDERED: 'مطلوب', COLLECTED: 'العينة اتستلمت', RESULTED: 'مستني اعتماد المعمل', FINAL: 'النتيجة جاهزة', CANCELLED: 'ملغي',
};
export const FLAG_AR: Record<ResultFlag, string> = { NORMAL: 'طبيعي', LOW: '↓ منخفض', HIGH: '↑ مرتفع' };
export const ROUTE_AR: Record<DrugRoute, string> = {
  ORAL: 'بالفم', IV: 'في الوريد', IM: 'في العضل', SC: 'تحت الجلد', INHALED: 'استنشاق', TOPICAL: 'موضعي', RECTAL: 'شرجي', OTHER: 'طريقة تانية',
};

export function range(low: number | null, high: number | null): string {
  if (low != null && high != null) return `${low} – ${high}`;
  if (high != null) return `≤ ${high}`;
  if (low != null) return `≥ ${low}`;
  return '';
}
