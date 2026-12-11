import { render, screen, waitFor } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { NutritionPage } from './NutritionPage';

vi.mock('../auth/AuthContext', () => ({
  useAuth: () => ({ me: { fullName: 'منى', department: 'NURSE', departments: ['NURSE'], permissions: { NUTRITION: ['VIEW', 'EDIT'] } } }),
}));
afterEach(() => vi.unstubAllGlobals());

describe('NutritionPage', () => {
  it('serves nothing to a fasting patient and shows recorded meals', async () => {
    const meals = { date: '2026-12-11', patients: [
      { admissionId: 'a1', patientName: 'كريم', patientMrn: '1', bedCode: '201', diet: { id: 'd', dietType: 'NPO', note: 'عملية الصبح', orderedBy: 'د. سامي', orderedAt: '' }, meals: {} },
      { admissionId: 'a2', patientName: 'هدى', patientMrn: '2', bedCode: '202', diet: null,
        meals: { BREAKFAST: { status: 'DELIVERED', note: null, recordedBy: 'منى', recordedAt: '' } } },
    ] };
    vi.stubGlobal('fetch', vi.fn(async (url: string) => new Response(JSON.stringify(url === '/api/v1/wards' ? [{ id: 'w1', name: 'جراحة', floor: null, beds: [] }] : meals), { status: 200 })));
    render(<NutritionPage />);
    await waitFor(() => expect(screen.getByText('كريم')).toBeInTheDocument());
    const kareem = screen.getByText('كريم').closest('tr')!;
    expect(kareem.querySelectorAll('button.cp-btn')).toHaveLength(0);
    expect(kareem).toHaveTextContent('صايم');
    const huda = screen.getByText('هدى').closest('tr')!;
    expect(huda).toHaveTextContent('اتسلمت');
    expect(huda.querySelectorAll('button.cp-btn')).toHaveLength(2);
  });
});
