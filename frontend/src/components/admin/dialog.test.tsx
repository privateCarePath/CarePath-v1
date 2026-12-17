import { fireEvent, render, screen } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';
import { Dialog } from './Dialog';

describe('Dialog', () => {
  it('focuses inside, closes on Escape, and gives focus back', () => {
    const onClose = vi.fn();
    const { rerender } = render(
      <>
        <button type="button">opener</button>
        <Dialog title="Remove" open={false} onClose={onClose}>
          <input aria-label="Reason" />
        </Dialog>
      </>,
    );
    screen.getByRole('button', { name: 'opener' }).focus();

    rerender(
      <>
        <button type="button">opener</button>
        <Dialog title="Remove" open onClose={onClose}>
          <input aria-label="Reason" />
        </Dialog>
      </>,
    );
    expect(screen.getByRole('dialog', { name: 'Remove' })).toBeInTheDocument();
    expect(screen.getByLabelText('Reason')).toHaveFocus();

    fireEvent.keyDown(document, { key: 'Escape' });
    expect(onClose).toHaveBeenCalledTimes(1);

    rerender(
      <>
        <button type="button">opener</button>
        <Dialog title="Remove" open={false} onClose={onClose}>
          <input aria-label="Reason" />
        </Dialog>
      </>,
    );
    expect(screen.getByRole('button', { name: 'opener' })).toHaveFocus();
  });

  it('does not close on Escape while busy', () => {
    const onClose = vi.fn();
    render(
      <Dialog title="Remove" open busy onClose={onClose}>
        <p>…</p>
      </Dialog>,
    );

    fireEvent.keyDown(document, { key: 'Escape' });

    expect(onClose).not.toHaveBeenCalled();
  });
});
