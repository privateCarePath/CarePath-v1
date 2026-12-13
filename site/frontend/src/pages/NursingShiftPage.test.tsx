import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { NursingShiftPage } from './NursingShiftPage';

vi.mock('../auth/AuthContext', () => ({
  useAuth: () => ({ me: { fullName: 'منى', department: 'NURSE', departments: ['NURSE'], permissions: { NURSING: ['VIEW', 'EDIT'], NURSING_ENTRY: ['VIEW', 'EDIT'] } } }),
}));
afterEach(() => vi.unstubAllGlobals());

const wards = [{ id: 'w1', name: 'باطنة', floor: null, beds: [] }];
const dose = (state: string, at: string) => ({ prescriptionId: 'rx1', drugName: 'Ceftriaxone', dose: '1 جم', route: 'IV', frequency: 'Q12H',
  instructions: null, scheduledAt: at, state, recordId: null, recordedBy: null, recordedAt: null, reason: null });
const mar = { window: { date: '2026-12-11', shift: 'DAY', from: '2026-12-11T06:00:00Z', to: '2026-12-11T18:00:00Z' }, patients: [
  { admissionId: 'a1', patientName: 'سعاد محمود', patientMrn: '7', bedCode: '301',
    doses: [dose('OVERDUE', '2026-12-11T06:00:00Z'), dose('UPCOMING', '2026-12-11T18:00:00Z')], prn: [] },
] };

describe('NursingShiftPage', () => {
  it('lists doses by state and records a skipped dose with its reason', async () => {
    document.cookie = 'XSRF-TOKEN=t; path=/';
    const fetchMock = vi.fn(async (url: string, _init?: RequestInit) => {
      if (url === '/api/v1/wards') return new Response(JSON.stringify(wards), { status: 200 });
      if (url.includes('/mar')) return new Response(JSON.stringify(mar), { status: 200 });
      return new Response('{}', { status: 201 });
    });
    vi.stubGlobal('fetch', fetchMock);
    render(<MemoryRouter><NursingShiftPage /></MemoryRouter>);
    await waitFor(() => expect(screen.getByText('سعاد محمود', { exact: false })).toBeInTheDocument());
    expect(screen.getByText('1', { selector: 'strong' }).parentElement).toHaveTextContent('جرعة متأخرة');
    // Only the overdue dose can be recorded now; the upcoming one has no buttons.
    expect(screen.getAllByRole('button', { name: 'اتدّت' })).toHaveLength(1);
    fireEvent.click(screen.getByRole('button', { name: 'متدّتش' }));
    fireEvent.click(screen.getByRole('button', { name: 'المريض رفض' }));
    await waitFor(() => expect(fetchMock.mock.calls.some(([u]) => u === '/api/v1/prescriptions/rx1/doses')).toBe(true));
    const call = fetchMock.mock.calls.find(([u]) => u === '/api/v1/prescriptions/rx1/doses')!;
    expect(JSON.parse(call[1]!.body as string)).toEqual({ scheduledAt: '2026-12-11T06:00:00Z', status: 'SKIPPED', reason: 'المريض رفض' });
  });
});
