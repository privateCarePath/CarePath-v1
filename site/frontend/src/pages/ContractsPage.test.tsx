import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { ContractForm } from './ContractsPage';

afterEach(() => vi.unstubAllGlobals());

describe('ContractForm', () => {
  it('previews the split and sends the terms with exclusions', async () => {
    document.cookie = 'XSRF-TOKEN=t; path=/';
    const fetchMock = vi.fn(async (url: string, _init?: RequestInit) => {
      if (url === '/api/v1/price-lists') return new Response(JSON.stringify([{ id: 'l1', name: 'قائمة أسعار النقدي', cash: true, active: true, current: null, pending: null }]), { status: 200 });
      if (url === '/api/v1/catalog/services') return new Response(JSON.stringify([{ id: 's1', code: 'CT_BRAIN', nameAr: 'أشعة مقطعية على المخ', nameEn: null, category: 'RADIOLOGY', specimen: null, parameters: [] }]), { status: 200 });
      return new Response(JSON.stringify({ id: 'c1' }), { status: 201 });
    });
    vi.stubGlobal('fetch', fetchMock);
    const onSaved = vi.fn();
    render(<ContractForm contract={null} onSaved={onSaved} />);
    await waitFor(() => expect(screen.getByText('أشعة مقطعية على المخ')).toBeInTheDocument());
    fireEvent.change(screen.getByLabelText('اسم الجهة'), { target: { value: 'مصر للتأمين' } });
    fireEvent.change(screen.getByLabelText('خصم التعاقد (%)'), { target: { value: '١٠' } });
    expect(screen.getByText(/الجهة 720.00 ج.م والمريض 180.00 ج.م/)).toBeInTheDocument();
    fireEvent.click(screen.getByLabelText('أشعة مقطعية على المخ'));
    fireEvent.click(screen.getByRole('button', { name: 'حفظ التعاقد' }));
    await waitFor(() => expect(onSaved).toHaveBeenCalled());
    const call = fetchMock.mock.calls.find(([u]) => u === '/api/v1/contracts')!;
    const body = JSON.parse(call[1]!.body as string);
    expect(body).toMatchObject({ name: 'مصر للتأمين', payerKind: 'INSURER', priceListId: 'l1', coveragePercent: 80, discountPercent: 10, maxPerAdmission: null,
      exclusions: [{ itemType: 'SERVICE', itemKey: 'CT_BRAIN' }] });
  });
});
