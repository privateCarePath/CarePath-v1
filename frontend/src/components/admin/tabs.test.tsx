import { fireEvent, render, screen } from '@testing-library/react';
import { useState } from 'react';
import { describe, expect, it } from 'vitest';
import { I18nProvider, type Locale } from '../../i18n/I18n';
import { Tabs } from './Tabs';

function Harness({ locale }: { locale: Locale }) {
  const [value, setValue] = useState('pending');
  return (
    <I18nProvider initialLocale={locale}>
      <Tabs
        label="Status"
        value={value}
        onChange={setValue}
        items={[
          { id: 'pending', label: 'Pending', count: 5 },
          { id: 'verified', label: 'Verified', count: 2 },
          { id: 'rejected', label: 'Rejected' },
        ]}
      />
    </I18nProvider>
  );
}

describe('Tabs', () => {
  it('marks the current tab with aria-selected and shows counts', () => {
    render(<Harness locale="en" />);

    const pending = screen.getByRole('tab', { name: /Pending/ });
    expect(pending).toHaveAttribute('aria-selected', 'true');
    expect(pending).toHaveAttribute('tabindex', '0');
    expect(pending).toHaveTextContent('5');
    expect(screen.getByRole('tab', { name: /Verified/ })).toHaveAttribute('aria-selected', 'false');
    expect(screen.getByRole('tab', { name: /Verified/ })).toHaveAttribute('tabindex', '-1');

    fireEvent.click(screen.getByRole('tab', { name: /Rejected/ }));
    expect(screen.getByRole('tab', { name: /Rejected/ })).toHaveAttribute('aria-selected', 'true');
  });

  it('moves with arrow keys (reversed in RTL)', () => {
    const { unmount } = render(<Harness locale="en" />);
    fireEvent.keyDown(screen.getByRole('tab', { name: /Pending/ }), { key: 'ArrowRight' });
    expect(screen.getByRole('tab', { name: /Verified/ })).toHaveAttribute('aria-selected', 'true');
    expect(screen.getByRole('tab', { name: /Verified/ })).toHaveFocus();
    unmount();

    render(<Harness locale="ar" />);
    fireEvent.keyDown(screen.getByRole('tab', { name: /Pending/ }), { key: 'ArrowLeft' });
    expect(screen.getByRole('tab', { name: /Verified/ })).toHaveAttribute('aria-selected', 'true');
    fireEvent.keyDown(screen.getByRole('tab', { name: /Verified/ }), { key: 'ArrowRight' });
    expect(screen.getByRole('tab', { name: /Pending/ })).toHaveAttribute('aria-selected', 'true');
    fireEvent.keyDown(screen.getByRole('tab', { name: /Pending/ }), { key: 'End' });
    expect(screen.getByRole('tab', { name: /Rejected/ })).toHaveAttribute('aria-selected', 'true');
  });
});
