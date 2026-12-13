import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { PatientPicker } from './PatientPicker';

afterEach(() => vi.unstubAllGlobals());

describe('PatientPicker', () => {
  it('searches with Latin digits and returns the chosen patient', async () => {
    const patient = { id: 'p1', mrn: '42', fullName: 'سارة محمود', nationalIdMasked: null, birthDate: null, age: 30, gender: 'FEMALE', phone: '01012345678' };
    const fetchMock = vi.fn().mockResolvedValue(new Response(JSON.stringify({ items: [patient], page: 0, size: 10, total: 1 }), { status: 200 }));
    vi.stubGlobal('fetch', fetchMock);
    const onPick = vi.fn();
    render(<PatientPicker onPick={onPick} canCreate={false} />);
    fireEvent.change(screen.getByLabelText('دوّر على المريض'), { target: { value: '٠١٠١٢' } });
    await waitFor(() => expect(screen.getByText('سارة محمود')).toBeInTheDocument());
    expect(fetchMock.mock.calls[0][0]).toContain('q=01012');
    fireEvent.click(screen.getByRole('button', { name: /سارة محمود/ }));
    expect(onPick).toHaveBeenCalledWith(patient);
  });

  it('registers a new patient even when placed inside another form', async () => {
    const created = { id: 'p2', mrn: '101', fullName: 'عادل فوزي', nationalIdMasked: null, birthDate: null, age: null, gender: 'MALE', phone: null };
    document.cookie = 'XSRF-TOKEN=t; path=/';
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(new Response(JSON.stringify(created), { status: 201 })));
    const onPick = vi.fn();
    const outerSubmit = vi.fn((e: { preventDefault: () => void }) => e.preventDefault());
    render(<form onSubmit={outerSubmit}><PatientPicker onPick={onPick} canCreate /></form>);
    fireEvent.click(screen.getByRole('button', { name: 'تسجيل مريض جديد' }));
    fireEvent.change(screen.getByLabelText('اسم المريض بالكامل'), { target: { value: 'عادل فوزي' } });
    fireEvent.click(screen.getByLabelText('ذكر'));
    fireEvent.click(screen.getByRole('button', { name: 'حفظ المريض' }));
    await waitFor(() => expect(onPick).toHaveBeenCalledWith(created));
    expect(outerSubmit).not.toHaveBeenCalled();
  });
});
