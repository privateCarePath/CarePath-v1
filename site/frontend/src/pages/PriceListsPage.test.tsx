import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { VersionEditor } from './PriceListsPage';

afterEach(() => vi.unstubAllGlobals());

describe('VersionEditor', () => {
  it('sends only the prices that changed', async () => {
    document.cookie = 'XSRF-TOKEN=t; path=/';
    const fetchMock = vi.fn(async (_url: string, _init?: RequestInit) => new Response('{}', { status: 201 }));
    vi.stubGlobal('fetch', fetchMock);
    const onDone = vi.fn();
    const lines = [
      { itemType: 'BED' as const, itemKey: 'FIRST', name: 'إقامة درجة أولى (الليلة)', group: 'BED', price: 1500 },
      { itemType: 'SERVICE' as const, itemKey: 'CBC', name: 'صورة دم كاملة', group: 'LAB', price: 150 },
    ];
    render(<VersionEditor listId="l1" lines={lines} onDone={onDone} onCancel={() => undefined} />);
    expect(screen.getByRole('button', { name: /حفظ النسخة/ })).toBeDisabled();
    fireEvent.change(screen.getByLabelText('سعر صورة دم كاملة'), { target: { value: '١٨٠' } });
    fireEvent.click(screen.getByRole('button', { name: 'حفظ النسخة (1 سعر اتغير)' }));
    await waitFor(() => expect(onDone).toHaveBeenCalled());
    const body = JSON.parse(fetchMock.mock.calls[0][1]!.body as string);
    expect(body.lines).toEqual([{ itemType: 'SERVICE', itemKey: 'CBC', price: 180 }]);
  });
});
