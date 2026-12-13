import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { BookingForm } from './OperationsPage';

afterEach(() => vi.unstubAllGlobals());

describe('BookingForm', () => {
  it('books with the Cairo local time and shows a room clash', async () => {
    document.cookie = 'XSRF-TOKEN=t; path=/';
    const fetchMock = vi.fn(async (url: string, init?: RequestInit) => {
      if (url.startsWith('/api/v1/admissions')) return new Response(JSON.stringify({ items: [{ id: 'a1', admissionNo: 'A1', patient: { fullName: 'سعاد محمود' }, bed: { code: '203' } }], page: 0, size: 200, total: 1 }), { status: 200 });
      if (url === '/api/v1/operations/procedures') return new Response(JSON.stringify([{ id: 'p1', code: 'HERNIA', nameAr: 'فتق إربي', defaultMinutes: 90 }]), { status: 200 });
      if (url === '/api/v1/operations/rooms') return new Response(JSON.stringify([{ id: 'r1', name: 'عمليات 1' }]), { status: 200 });
      if (init?.method === 'POST') return new Response(JSON.stringify({ code: 'ROOM_BUSY', message: 'عمليات 1 محجوزة من 10:00 لـ 12:00. اختار وقت تاني أو غرفة تانية.' }), { status: 409 });
      return new Response('{}', { status: 404 });
    });
    vi.stubGlobal('fetch', fetchMock);
    render(<BookingForm day="2026-12-13" onDone={() => undefined} onCancel={() => undefined} />);
    await waitFor(() => expect(screen.getByText('فتق إربي')).toBeInTheDocument());
    fireEvent.change(screen.getByLabelText('المريض *'), { target: { value: 'a1' } });
    fireEvent.change(screen.getByLabelText('العملية *'), { target: { value: 'p1' } });
    fireEvent.change(screen.getByLabelText('الجراح *'), { target: { value: 'د. كريم' } });
    fireEvent.change(screen.getByLabelText('التاريخ والوقت *'), { target: { value: '2026-12-13T11:00' } });
    fireEvent.click(screen.getByLabelText('إقرار موافقة العملية مرفوع'));
    fireEvent.click(screen.getByRole('button', { name: 'حجز العملية' }));
    await waitFor(() => expect(screen.getByRole('alert')).toHaveTextContent('محجوزة من 10:00'));
    const call = fetchMock.mock.calls.find(([u, i]) => u === '/api/v1/operations' && i?.method === 'POST')!;
    expect(JSON.parse(call[1]!.body as string)).toMatchObject({ admissionId: 'a1', procedureId: 'p1', roomId: 'r1', startsAt: '2026-12-13T11:00', minutes: 90,
      surgeryConsent: true, anesthesiaConsent: false });
    expect((call[1]!.headers as Record<string, string>)['Idempotency-Key']).toBeTruthy();
  });
});
