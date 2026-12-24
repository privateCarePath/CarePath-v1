import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { I18nProvider, type Locale } from '../../i18n/I18n';
import { InviteLinkPanel } from './InviteLinkPanel';

const toCanvas = vi.hoisted(() => vi.fn(async () => undefined));
vi.mock('qrcode', () => ({ default: { toCanvas }, toCanvas }));

const LINK = { inviteUrl: 'https://app.carepath.test/invite#token=abc123', expiresAt: '2026-12-20T10:00:00Z' };

function show(locale: Locale = 'en', onClose = vi.fn()) {
  render(
    <I18nProvider initialLocale={locale}>
      <InviteLinkPanel link={LINK} clinicName="Nile Family Clinic" onClose={onClose} />
    </I18nProvider>,
  );
  return onClose;
}

let writeText: ReturnType<typeof vi.fn>;
beforeEach(() => {
  localStorage.clear();
  sessionStorage.clear();
  writeText = vi.fn(async () => undefined);
  Object.defineProperty(navigator, 'clipboard', { value: { writeText }, configurable: true });
  toCanvas.mockClear();
});
afterEach(() => vi.restoreAllMocks());

describe('InviteLinkPanel', () => {
  it('copies the link to the clipboard and says so', async () => {
    show();

    fireEvent.click(screen.getByRole('button', { name: 'Copy link' }));

    await waitFor(() => expect(writeText).toHaveBeenCalledWith(LINK.inviteUrl));
    expect(await screen.findByRole('status')).toHaveTextContent('Copied');
  });

  it('builds a wa.me link with the clinic name, link and expiry, opened with noopener', () => {
    show();

    const wa = screen.getByRole('link', { name: /WhatsApp/ });
    const href = wa.getAttribute('href')!;
    expect(href.startsWith('https://wa.me/?text=')).toBe(true);
    const text = decodeURIComponent(href.slice('https://wa.me/?text='.length));
    expect(text).toContain('Nile Family Clinic');
    expect(text).toContain(LINK.inviteUrl);
    expect(text).toContain('20 December 2026');
    expect(wa).toHaveAttribute('target', '_blank');
    expect(wa.getAttribute('rel')).toContain('noopener');
  });

  it('draws the QR on a canvas when asked', async () => {
    show();
    expect(toCanvas).not.toHaveBeenCalled();

    fireEvent.click(screen.getByRole('button', { name: 'Show QR code' }));

    await waitFor(() => expect(toCanvas).toHaveBeenCalled());
    const [canvas, text] = toCanvas.mock.calls[0] as unknown as [HTMLCanvasElement, string];
    expect(canvas.tagName).toBe('CANVAS');
    expect(text).toBe(LINK.inviteUrl);
  });

  it('says the link works once and until the expiry date', () => {
    show();

    expect(screen.getByText(/works once/i)).toHaveTextContent('20 December 2026');
  });

  it('says it in Arabic by default', () => {
    show('ar');

    expect(screen.getByRole('button', { name: 'انسخ الرابط' })).toBeInTheDocument();
    expect(screen.getByText(/مرة واحدة/)).toBeInTheDocument();
  });

  it('keeps the Arabic date in its order', () => {
    show('ar');

    const line = screen.getByText(/مرة واحدة/);
    expect(line).toHaveTextContent('20 ديسمبر 2026');
    // Inside a left-to-right island, the year would stand between the day and the month.
    for (const el of line.querySelectorAll('[dir="ltr"]')) expect(el).not.toHaveTextContent('ديسمبر');
  });

  it('keeps nothing in storage', async () => {
    const setItem = vi.spyOn(Storage.prototype, 'setItem');
    show();

    fireEvent.click(screen.getByRole('button', { name: 'Copy link' }));
    fireEvent.click(screen.getByRole('button', { name: 'Show QR code' }));
    await waitFor(() => expect(toCanvas).toHaveBeenCalled());

    expect(setItem).not.toHaveBeenCalled();
    expect(JSON.stringify({ ...localStorage, ...sessionStorage })).not.toContain('abc123');
  });

  it('closes with Done', () => {
    const onClose = show();

    fireEvent.click(screen.getByRole('button', { name: 'Done' }));

    expect(onClose).toHaveBeenCalled();
  });
});
