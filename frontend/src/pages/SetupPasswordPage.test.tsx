import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { SetupPasswordPage } from './SetupPasswordPage';

afterEach(() => {
  vi.unstubAllGlobals();
  window.history.replaceState(null, '', '/');
});

describe('SetupPasswordPage', () => {
  it('takes the token from the link and sends the new password once it is strong and confirmed', async () => {
    document.cookie = 'XSRF-TOKEN=t; path=/';
    window.history.replaceState(null, '', '/setup-password#token=abc123');
    const fetchMock = vi.fn(async (_u: string, _i?: RequestInit) => new Response(null, { status: 204 }));
    vi.stubGlobal('fetch', fetchMock);
    render(<MemoryRouter><SetupPasswordPage /></MemoryRouter>);
    const save = screen.getByRole('button', { name: 'حفظ كلمة السر' });
    fireEvent.change(screen.getByLabelText('كلمة السر الجديدة'), { target: { value: 'short1' } });
    expect(save).toBeDisabled();
    fireEvent.change(screen.getByLabelText('كلمة السر الجديدة'), { target: { value: 'Ward-Pass-2026' } });
    fireEvent.change(screen.getByLabelText('اكتبها تاني'), { target: { value: 'Ward-Pass-2025' } });
    expect(screen.getByText('الاتنين مش زي بعض')).toBeInTheDocument();
    fireEvent.change(screen.getByLabelText('اكتبها تاني'), { target: { value: 'Ward-Pass-2026' } });
    fireEvent.click(save);
    await waitFor(() => expect(screen.getByRole('status')).toHaveTextContent('اتحفظت'));
    const [url, init] = fetchMock.mock.calls.find(([u]) => u === '/api/v1/auth/password/setup')!;
    expect(url).toBe('/api/v1/auth/password/setup');
    expect(JSON.parse(init!.body as string)).toEqual({ token: 'abc123', newPassword: 'Ward-Pass-2026' });
    expect(window.location.hash).toBe(''); // the used token leaves the address bar
  });

  it('explains an expired link', async () => {
    document.cookie = 'XSRF-TOKEN=t; path=/';
    window.history.replaceState(null, '', '/setup-password#token=old');
    vi.stubGlobal('fetch', vi.fn(async () => new Response(JSON.stringify({ code: 'INVALID_CREDENTIALS', message: 'x' }), { status: 401 })));
    render(<MemoryRouter><SetupPasswordPage /></MemoryRouter>);
    fireEvent.change(screen.getByLabelText('كلمة السر الجديدة'), { target: { value: 'Ward-Pass-2026' } });
    fireEvent.change(screen.getByLabelText('اكتبها تاني'), { target: { value: 'Ward-Pass-2026' } });
    fireEvent.click(screen.getByRole('button', { name: 'حفظ كلمة السر' }));
    await waitFor(() => expect(screen.getByRole('alert')).toHaveTextContent('انتهى أو اتستخدم'));
  });
});
