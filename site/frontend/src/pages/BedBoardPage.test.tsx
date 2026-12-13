import { render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { BedBoardPage } from './BedBoardPage';

let perms: Record<string, string[]> = {};
vi.mock('../auth/AuthContext', () => ({ useAuth: () => ({ me: { department: 'RECEPTION', departments: ['RECEPTION'], permissions: perms } }) }));

const wards = [{ id: 'w', name: 'جراحة', floor: null, beds: [
  { id: 'b1', code: '201', bedClass: 'FIRST', status: 'OCCUPIED', admissionId: 'a1', patientName: 'محمد علي', patientMrn: '17', admittedAt: '2026-12-09T08:00:00Z' },
  { id: 'b2', code: '202', bedClass: 'FIRST', status: 'CLEANING', admissionId: null, patientName: null, patientMrn: null, admittedAt: null },
  { id: 'b3', code: '203', bedClass: 'FIRST', status: 'FREE', admissionId: null, patientName: null, patientMrn: null, admittedAt: null },
] }];

afterEach(() => vi.unstubAllGlobals());

describe('BedBoardPage', () => {
  it('shows who is in each bed and the actions reception may take', async () => {
    perms = { BEDS: ['VIEW', 'EDIT'], ADT: ['VIEW', 'EDIT'] };
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(new Response(JSON.stringify(wards), { status: 200 })));
    render(<MemoryRouter><BedBoardPage /></MemoryRouter>);
    await waitFor(() => expect(screen.getByText('محمد علي')).toBeInTheDocument());
    expect(screen.getByRole('button', { name: 'خلص التنظيف' })).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'دخّل مريض هنا' })).toHaveAttribute('href', '/admissions/new?bed=b3');
  });

  it('hides actions from a department that may only look', async () => {
    perms = { BEDS: ['VIEW'] };
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(new Response(JSON.stringify(wards), { status: 200 })));
    render(<MemoryRouter><BedBoardPage /></MemoryRouter>);
    await waitFor(() => expect(screen.getByText('محمد علي')).toBeInTheDocument());
    expect(screen.queryByRole('button', { name: 'خلص التنظيف' })).not.toBeInTheDocument();
    expect(screen.queryByRole('link', { name: 'دخّل مريض هنا' })).not.toBeInTheDocument();
  });
});
