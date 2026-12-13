import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { PaymentForm } from './PaymentsPage';
import type { Account } from '../api/billing';

afterEach(() => vi.unstubAllGlobals());

const account = {
  admissionId: 'a1', admissionNo: 'A2026-00001', patient: null, bedCode: '201', wardName: 'جراحة', payerType: 'CASH', contractName: null,
  status: 'ACTIVE', admittedAt: '', endedAt: null, charges: [], discounts: [], payments: [],
  totals: { gross: 1650, discount: 0, net: 1650, paid: 0, balance: 1650 },
} as unknown as Account;

describe('PaymentForm', () => {
  it('suggests the balance, hides refunds from reception, and sends an idempotency key', async () => {
    document.cookie = 'XSRF-TOKEN=t; path=/';
    const fetchMock = vi.fn(async (_url: string, _init?: RequestInit) => new Response(JSON.stringify({ receiptNo: 'R2026-000001' }), { status: 201 }));
    vi.stubGlobal('fetch', fetchMock);
    const onDone = vi.fn();
    render(<PaymentForm account={account} canRefund={false} onDone={onDone} />);
    expect(screen.getByLabelText('المبلغ (ج.م)')).toHaveValue('1650.00');
    expect(screen.queryByLabelText('مرتجع')).not.toBeInTheDocument();
    fireEvent.change(screen.getByLabelText('المبلغ (ج.م)'), { target: { value: '١٠٠٠' } });
    fireEvent.change(screen.getByLabelText('طريقة الدفع'), { target: { value: 'INSTAPAY' } });
    fireEvent.change(screen.getByLabelText('رقم العملية / المرجع'), { target: { value: 'IP-778' } });
    fireEvent.click(screen.getByRole('button', { name: /استلام/ }));
    await waitFor(() => expect(onDone).toHaveBeenCalled());
    const [url, init] = fetchMock.mock.calls[0];
    expect(url).toBe('/api/v1/admissions/a1/payments');
    expect(JSON.parse(init!.body as string)).toEqual({ type: 'DEPOSIT', method: 'INSTAPAY', amount: 1000, reference: 'IP-778' });
    expect((init!.headers as Record<string, string>)['Idempotency-Key']).toBeTruthy();
  });
});
