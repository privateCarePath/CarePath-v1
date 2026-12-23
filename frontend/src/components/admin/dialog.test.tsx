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

  // A button that is disabled while it works drops the focus to the page body.
  it.each([
    ['Tab', false, 'first'],
    ['Shift+Tab', true, 'last'],
  ])('%s brings a lost focus back into the dialog', (_, shiftKey, target) => {
    render(
      <>
        <Dialog title="Remove" open onClose={vi.fn()}>
          <button type="button">first</button>
          <button type="button">last</button>
        </Dialog>
        <a href="/behind">behind</a>
      </>,
    );
    (document.activeElement as HTMLElement).blur();
    expect(document.body).toHaveFocus();

    fireEvent.keyDown(document.body, { key: 'Tab', shiftKey });

    expect(screen.getByRole('button', { name: target })).toHaveFocus();
  });

  it.each([
    ['Tab', false],
    ['Shift+Tab', true],
  ])('%s stays in the dialog while everything in it is disabled', (_, shiftKey) => {
    render(
      <Dialog title="Remove" open busy onClose={vi.fn()}>
        <button type="button" disabled>
          Working
        </button>
      </Dialog>,
    );
    (document.activeElement as HTMLElement).blur();

    const letThrough = fireEvent.keyDown(document.body, { key: 'Tab', shiftKey });

    expect(letThrough).toBe(false);
    expect(screen.getByRole('dialog')).toHaveFocus();
  });
});
