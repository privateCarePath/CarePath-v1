import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { ResultEntry } from './ResultsPage';
import { ResultTable } from '../components/chart/ResultsPanel';

afterEach(() => vi.unstubAllGlobals());

const order = {
  id: 'o1', admissionId: 'a1', patientName: 'محمد', patientMrn: '1', bedCode: '201', wardName: 'جراحة',
  service: { id: 's1', code: 'CBC', nameAr: 'صورة دم كاملة', category: 'LAB' as const, specimen: null },
  priority: 'ROUTINE' as const, note: null, status: 'COLLECTED' as const, orderedAt: '2026-12-11T08:00:00Z', orderedBy: 'د. سامي',
  collectedAt: null, resultedAt: null, resultedBy: null, approvedAt: '2026-12-11T10:00:00Z', approvedBy: 'معمل', critical: false,
  comment: null, results: [], acknowledgedAt: null, cancelReason: null,
};
const service = { id: 's1', code: 'CBC', nameAr: 'صورة دم كاملة', nameEn: null, category: 'LAB' as const, specimen: null,
  parameters: [{ id: 'p1', name: 'Hb', unit: 'g/dL', refLow: 12, refHigh: 17.5 }, { id: 'p2', name: 'WBC', unit: '×10³/µL', refLow: 4, refHigh: 11 }] };

describe('lab results', () => {
  it('sends only filled values, with Arabic digits converted', async () => {
    document.cookie = 'XSRF-TOKEN=t; path=/';
    const fetchMock = vi.fn().mockResolvedValue(new Response('{}', { status: 200 }));
    vi.stubGlobal('fetch', fetchMock);
    const onSaved = vi.fn();
    render(<ResultEntry order={order} service={service} onSaved={onSaved} onCancel={() => undefined} />);
    expect(screen.getByText('12 – 17.5')).toBeInTheDocument();
    fireEvent.change(screen.getByLabelText('Hb'), { target: { value: '٩٫١' } });
    fireEvent.click(screen.getByRole('button', { name: 'حفظ النتيجة' }));
    await waitFor(() => expect(onSaved).toHaveBeenCalled());
    expect(JSON.parse(fetchMock.mock.calls[0][1].body)).toEqual({ values: [{ parameterId: 'p1', value: '9.1' }], comment: null, critical: false });
  });

  it('shows abnormal values with their flag', () => {
    render(<ResultTable order={{ ...order, status: 'FINAL', results: [
      { name: 'Hb', value: '9.1', unit: 'g/dL', refLow: 12, refHigh: 17.5, flag: 'LOW' },
      { name: 'WBC', value: '7', unit: '×10³/µL', refLow: 4, refHigh: 11, flag: 'NORMAL' },
    ] }} />);
    expect(screen.getByText('↓ منخفض')).toBeInTheDocument();
    expect(screen.getAllByText(/منخفض|مرتفع/)).toHaveLength(1);
  });
});
