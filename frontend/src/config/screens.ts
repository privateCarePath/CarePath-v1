import catalog from './catalog.json';

export type Department = 'RECEPTION' | 'OUTPATIENT' | 'DOCTOR' | 'NURSE' | 'FINANCE' | 'PHARMACY' | 'LAB' | 'ADMIN';
export type Action = 'VIEW' | 'EDIT' | 'APPROVE';
export type Permissions = Partial<Record<string, Action[]>>;

export interface ScreenDef {
  code: string;
  nameAr: string;
  path: string;
  milestone: string;
  inMenu: boolean;
  menuAction: Action;
}

// Route and build milestone per screen. Names come from the shared catalog (same matrix as the backend).
// menuAction: the action a department needs for the screen to appear in its menu (default VIEW).
const META: Record<string, { path: string; milestone: string; inMenu?: boolean; menuAction?: Action }> = {
  HOME: { path: '/', milestone: 'M0' },
  BEDS: { path: '/beds', milestone: 'M1' },
  ADT: { path: '/admissions/new', milestone: 'M1' },
  TRANSFER: { path: '/transfers', milestone: 'M1' },
  // Reception can view requests, but it receives them on the admit screen; only senders get the menu item.
  ADMISSION_REQUEST: { path: '/admission-requests', milestone: 'M1', menuAction: 'EDIT' },
  DISCHARGE: { path: '/discharge', milestone: 'M4' },
  ROUND: { path: '/rounds', milestone: 'M2' },
  ORDERS: { path: '/orders', milestone: 'M2' },
  RESULTS: { path: '/results', milestone: 'M2' },
  OPERATIONS: { path: '/operations', milestone: 'M6' },
  NURSING: { path: '/nursing', milestone: 'M3' },
  NURSING_ENTRY: { path: '/nursing/entry', milestone: 'M3', inMenu: false },
  NUTRITION: { path: '/nutrition', milestone: 'M3' },
  PHARMACY: { path: '/pharmacy', milestone: 'M6' },
  DEVICES: { path: '/devices', milestone: 'M7' },
  ACCOUNT: { path: '/accounts', milestone: 'M4' },
  PAYMENTS: { path: '/payments', milestone: 'M4' },
  CONTRACTS: { path: '/contracts', milestone: 'M5' },
  PRICE_LISTS: { path: '/price-lists', milestone: 'M5', inMenu: false },
  REPORTS: { path: '/reports', milestone: 'M7' },
  USERS: { path: '/settings/users', milestone: 'M0' },
  SUBSCRIPTION: { path: '/settings/subscription', milestone: 'M7', inMenu: false },
  DATA_IMPORT: { path: '/settings/import', milestone: 'M7', inMenu: false },
  SYSTEM_STATUS: { path: '/settings/status', milestone: 'M7', inMenu: false },
  INSTALL: { path: '/install', milestone: 'M7', inMenu: false },
};

export const SCREENS: ScreenDef[] = catalog.screens.map((s) => ({
  code: s.code,
  nameAr: s.nameAr,
  path: META[s.code]?.path ?? '/' + s.code.toLowerCase(),
  milestone: META[s.code]?.milestone ?? 'M7',
  inMenu: META[s.code]?.inMenu ?? true,
  menuAction: META[s.code]?.menuAction ?? 'VIEW',
}));

export const DEPARTMENTS: { code: Department; nameAr: string }[] = catalog.departments as { code: Department; nameAr: string }[];

export function departmentName(code: Department): string {
  return DEPARTMENTS.find((d) => d.code === code)?.nameAr ?? code;
}

export function can(permissions: Permissions, screen: string, action: Action = 'VIEW'): boolean {
  return (permissions[screen] ?? []).includes(action);
}

/** The side menu: only screens this department may open, in a fixed order. */
export function menuFor(permissions: Permissions): ScreenDef[] {
  return SCREENS.filter((s) => s.inMenu && (s.code === 'HOME' || can(permissions, s.code, s.menuAction)));
}
