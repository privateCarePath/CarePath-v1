import { describe, expect, it } from 'vitest';
import { can, menuFor } from './screens';

describe('menu built from the permission matrix', () => {
  it('shows a nurse only nursing screens plus home', () => {
    const menu = menuFor({ NURSING: ['VIEW', 'EDIT'], NUTRITION: ['VIEW'], DEVICES: ['VIEW'], HOME: ['VIEW'] });
    expect(menu.map((s) => s.code)).toEqual(['HOME', 'NURSING', 'NUTRITION', 'DEVICES']);
  });

  it('never lists a screen without VIEW', () => {
    const menu = menuFor({ PAYMENTS: [] });
    expect(menu.map((s) => s.code)).not.toContain('PAYMENTS');
  });

  it('shows the admission request screen only to departments that send requests', () => {
    expect(menuFor({ ADMISSION_REQUEST: ['VIEW'] }).map((s) => s.code)).not.toContain('ADMISSION_REQUEST');
    expect(menuFor({ ADMISSION_REQUEST: ['VIEW', 'EDIT'] }).map((s) => s.code)).toContain('ADMISSION_REQUEST');
  });

  it('checks actions separately', () => {
    expect(can({ ORDERS: ['VIEW'] }, 'ORDERS', 'EDIT')).toBe(false);
    expect(can({ ORDERS: ['VIEW', 'EDIT'] }, 'ORDERS', 'EDIT')).toBe(true);
  });
});
