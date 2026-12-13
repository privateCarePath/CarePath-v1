import { render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { DischargeDetail } from './DischargePage';

vi.mock('../auth/AuthContext', () => ({
  useAuth: () => ({ me: { fullName: 'منى', department: 'RECEPTION', departments: ['RECEPTION'], permissions: { DISCHARGE: ['VIEW', 'EDIT', 'APPROVE'] } } }),
}));
afterEach(() => vi.unstubAllGlobals());

describe('DischargeDetail', () => {
  it('keeps the discharge button off until every blocking item is done, and links to the cashier', async () => {
    const checklist = { admissionId: 'a1', status: 'ACTIVE', order: null, ready: false, totals: { gross: 1650, discount: 0, net: 1650, paid: 0, balance: 1650 },
      items: [
        { key: 'DOCTOR_ORDER', label: 'أمر الخروج من الطبيب', done: false, blocking: true, detail: null },
        { key: 'PENDING_ORDERS', label: 'مفيش تحاليل أو أشعة لسه شغالة', done: true, blocking: true, detail: null },
        { key: 'BALANCE', label: 'الحساب متسدد', done: false, blocking: true, detail: 'باقي 1650.00 ج.م' },
      ] };
    vi.stubGlobal('fetch', vi.fn(async (url: string) =>
      new Response(JSON.stringify(url.includes('checklist') ? checklist : { admission: null }), { status: 200 })));
    render(<MemoryRouter><DischargeDetail admissionId="a1" /></MemoryRouter>);
    await waitFor(() => expect(screen.getByText('أمر الخروج من الطبيب')).toBeInTheDocument());
    expect(screen.getByRole('button', { name: 'تأكيد خروج المريض' })).toBeDisabled();
    expect(screen.getByRole('link', { name: /روح للماليات/ })).toHaveAttribute('href', '/payments?admission=a1');
    // Reception is not a doctor: no order form.
    expect(screen.queryByText('كتابة أمر الخروج')).not.toBeInTheDocument();
  });
});
