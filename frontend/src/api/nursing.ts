import type { DrugRoute } from './clinical';

export type FrequencyCode = 'ONCE' | 'Q4H' | 'Q6H' | 'Q8H' | 'Q12H' | 'Q24H' | 'PRN';
export type Shift = 'DAY' | 'NIGHT';
export type DoseState = 'UPCOMING' | 'DUE' | 'OVERDUE' | 'GIVEN' | 'SKIPPED';
export type DietType = 'REGULAR' | 'SOFT' | 'LIQUID' | 'CLEAR_LIQUID' | 'DIABETIC' | 'LOW_SALT' | 'RENAL' | 'LOW_FAT' | 'TUBE_FEEDING' | 'NPO';
export type Meal = 'BREAKFAST' | 'LUNCH' | 'DINNER';
export type MealStatus = 'DELIVERED' | 'REFUSED';
export type FluidDirection = 'INTAKE' | 'OUTPUT';
export type FluidKind = 'ORAL' | 'IV' | 'TUBE' | 'URINE' | 'DRAIN' | 'VOMIT' | 'STOOL' | 'OTHER';

export interface Dose {
  prescriptionId: string; drugName: string; dose: string; route: DrugRoute; frequency: FrequencyCode; instructions: string | null;
  scheduledAt: string; state: DoseState; recordId: string | null; recordedBy: string | null; recordedAt: string | null; reason: string | null; onWard: number | null;
}
export interface Prn { prescriptionId: string; drugName: string; dose: string; route: DrugRoute; instructions: string | null; givenThisShift: string[]; onWard: number | null }
export interface PatientMar { admissionId: string; patientName: string; patientMrn: string; bedCode: string; doses: Dose[]; prn: Prn[] }
export interface Mar { window: { date: string; shift: Shift; from: string; to: string }; patients: PatientMar[] }

export interface Vitals {
  id: string; measuredAt: string; temperature: number | null; pulse: number | null; respRate: number | null; bpSystolic: number | null;
  bpDiastolic: number | null; spo2: number | null; pain: number | null; bloodSugar: number | null; note: string | null;
  recordedBy: string | null; flags: Record<string, 'LOW' | 'HIGH'>;
}
export interface FluidEntry { id: string; direction: FluidDirection; kind: FluidKind; amountMl: number; measuredAt: string; note: string | null; recordedBy: string | null }
export interface FluidDay { date: string; intakeMl: number; outputMl: number; balanceMl: number; entries: FluidEntry[] }
export interface NursingNote { id: string; note: string; author: string | null; createdAt: string }

export interface Diet { id: string; dietType: DietType; note: string | null; orderedBy: string | null; orderedAt: string }
export interface MealRecord { status: MealStatus; note: string | null; recordedBy: string | null; recordedAt: string }
export interface PatientMeals { admissionId: string; patientName: string; patientMrn: string; bedCode: string; diet: Diet | null; meals: Partial<Record<Meal, MealRecord>> }
export interface WardMeals { date: string; patients: PatientMeals[] }

export const FREQUENCY_AR: Record<FrequencyCode, string> = {
  ONCE: 'مرة واحدة', Q4H: 'كل 4 ساعات', Q6H: 'كل 6 ساعات', Q8H: 'كل 8 ساعات', Q12H: 'كل 12 ساعة', Q24H: 'مرة في اليوم', PRN: 'عند اللزوم',
};
export const DOSE_STATE_AR: Record<DoseState, string> = {
  UPCOMING: 'جاية', DUE: 'ميعادها دلوقتي', OVERDUE: 'متأخرة', GIVEN: 'اتدّت', SKIPPED: 'متدّتش',
};
export const SKIP_REASONS = ['المريض رفض', 'المريض صايم', 'الدوا مش موجود', 'المريض مش في السرير (أشعة / عمليات)', 'أمر الطبيب'];
export const DIET_AR: Record<DietType, string> = {
  REGULAR: 'عادي', SOFT: 'طري', LIQUID: 'سوائل', CLEAR_LIQUID: 'سوائل شفافة', DIABETIC: 'سكري', LOW_SALT: 'قليل الملح',
  RENAL: 'مرضى الكلى', LOW_FAT: 'قليل الدهون', TUBE_FEEDING: 'تغذية بالأنبوب', NPO: 'صايم (NPO)',
};
export const MEAL_AR: Record<Meal, string> = { BREAKFAST: 'الفطار', LUNCH: 'الغدا', DINNER: 'العشا' };
export const FLUID_KIND_AR: Record<FluidKind, string> = {
  ORAL: 'بالفم', IV: 'محاليل وريد', TUBE: 'أنبوب', URINE: 'بول', DRAIN: 'درنقة', VOMIT: 'ترجيع', STOOL: 'براز', OTHER: 'تاني',
};
export const INTAKE_KINDS: FluidKind[] = ['ORAL', 'IV', 'TUBE', 'OTHER'];
export const OUTPUT_KINDS: FluidKind[] = ['URINE', 'DRAIN', 'VOMIT', 'STOOL', 'OTHER'];
