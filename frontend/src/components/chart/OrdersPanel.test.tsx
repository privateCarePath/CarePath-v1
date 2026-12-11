import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { NewOrder } from './OrdersPanel';

afterEach(() => vi.unstubAllGlobals());

const catalog = [
  { id: 's1', code: 'CBC', nameAr: 'صورة دم كاملة', nameEn: 'Complete blood count', category: 'LAB', specimen: null, parameters: [] },
  { id: 's2', code: 'KFT', nameAr: 'وظائف كلى', nameEn: null, category: 'LAB', specimen: null, parameters: [] },
  { id: 's3', code: 'CXR', nameAr: 'أشعة صدر', nameEn: null, category: 'RADIOLOGY', specimen: null, parameters: [] },
];

describe('NewOrder', () => {
  it('sends the ticked tests together with the priority and an idempotency key', async () => {
    document.cookie = 'XSRF-TOKEN=t; path=/';
    const fetchMock = vi.fn()
      .mockResolvedValueOnce(new Response(JSON.stringify(catalog), { status: 200 }))
      .mockResolvedValueOnce(new Response(JSON.stringify([{}, {}]), { status: 201 }));
    vi.stubGlobal('fetch', fetchMock);
    const onDone = vi.fn();
    render(<NewOrder admissionId="a1" onDone={onDone} onCancel={() => undefined} />);
    await waitFor(() => expect(screen.getByText('صورة دم كاملة')).toBeInTheDocument());
    expect(screen.queryByText('أشعة صدر')).not.toBeInTheDocument();
    fireEvent.click(screen.getByLabelText(/صورة دم كاملة/));
    fireEvent.click(screen.getByRole('radio', { name: 'أشعة' }));
    fireEvent.click(screen.getByLabelText(/أشعة صدر/));
    fireEvent.click(screen.getByLabelText('فوري'));
    fireEvent.click(screen.getByRole('button', { name: 'ابعت الطلب (2)' }));
    await waitFor(() => expect(onDone).toHaveBeenCalledWith(2));
    const [url, init] = fetchMock.mock.calls[1];
    expect(url).toBe('/api/v1/admissions/a1/orders');
    expect(JSON.parse(init.body)).toEqual({ serviceIds: ['s1', 's3'], priority: 'STAT', note: null });
    expect(init.headers['Idempotency-Key']).toBeTruthy();
  });
});
