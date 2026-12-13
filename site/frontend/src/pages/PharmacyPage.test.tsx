import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { DispensePanel } from './PharmacyPage';

afterEach(() => vi.unstubAllGlobals());

const detail = (status: string) => ({
  request: { id: 'q1', requestedAt: '2026-12-12T07:30:00Z', wardName: 'جراحة', bedCode: '201', patientName: 'إبراهيم حسن', admissionId: 'a0', items: 2, status, requestedBy: 'منى' },
  note: null, contractName: null, dispensedBy: null, dispensedAt: null, total: 270, patientTotal: 270,
  lines: [
    { id: 'l1', prescriptionId: 'rx1', drugId: 'd1', drugName: 'سيفترياكسون 1 جم', dose: '1 جم', frequency: 'Q8H', requested: 3, dispensed: 0, returned: 0, onHand: 140, unitPrice: 180, amount: 540, patientAmount: 540 },
    { id: 'l2', prescriptionId: 'rx2', drugId: 'd2', drugName: 'أوميبرازول 40 مجم', dose: '40 مجم', frequency: 'Q24H', requested: 2, dispensed: 0, returned: 0, onHand: 1, unitPrice: 75, amount: 150, patientAmount: 150 },
  ],
});

describe('DispensePanel', () => {
  it('starts each line at what is in stock and sends the quantities', async () => {
    document.cookie = 'XSRF-TOKEN=t; path=/';
    const fetchMock = vi.fn(async (_url: string, init?: RequestInit) =>
      new Response(JSON.stringify(detail(init?.method === 'POST' ? 'DISPENSED' : 'NEW')), { status: 200 }));
    vi.stubGlobal('fetch', fetchMock);
    const onDone = vi.fn();
    render(<DispensePanel id="q1" canDispense onDone={onDone} />);
    await waitFor(() => expect(screen.getByLabelText('المصروف من أوميبرازول 40 مجم')).toHaveValue('1'));
    expect(screen.getByText('1 بس')).toBeInTheDocument();
    fireEvent.change(screen.getByLabelText('المصروف من سيفترياكسون 1 جم'), { target: { value: '٢' } });
    fireEvent.click(screen.getByRole('button', { name: 'صرف وتسجيل على الحساب' }));
    await waitFor(() => expect(onDone).toHaveBeenCalled());
    const post = fetchMock.mock.calls.find(([, i]) => i?.method === 'POST')!;
    expect(JSON.parse(post[1]!.body as string)).toEqual({ lines: [{ lineId: 'l1', quantity: 2 }, { lineId: 'l2', quantity: 1 }] });
    expect(screen.getByRole('status')).toHaveTextContent('اتصرف');
  });
});
