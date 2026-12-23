import { useEffect, useId, useRef, type ReactNode } from 'react';

/** Where Tab stops for this item: the browser gives a group of radios one stop, the chosen one if there is one. */
function stopOf(item: HTMLElement, items: HTMLElement[]): HTMLElement {
  if (!(item instanceof HTMLInputElement) || item.type !== 'radio' || !item.name) return item;
  const group = items.filter(
    (el): el is HTMLInputElement => el instanceof HTMLInputElement && el.type === 'radio' && el.name === item.name,
  );
  return group.find((radio) => radio.checked) ?? group[0];
}

/**
 * A modal on the Broadsheet `.dialog`. Escape and the backdrop close it (unless `busy`); focus
 * moves inside on open, stays inside on Tab, and goes back to where it was on close.
 * `variant="sheet"` is the side panel: beside the page on desktop, full screen on phones.
 */
export function Dialog({
  title,
  open,
  onClose,
  busy = false,
  variant = 'dialog',
  children,
}: {
  title: ReactNode;
  open: boolean;
  onClose: () => void;
  busy?: boolean;
  variant?: 'dialog' | 'sheet';
  children: ReactNode;
}) {
  const titleId = useId();
  const box = useRef<HTMLDivElement>(null);
  const closeRef = useRef(onClose);
  closeRef.current = onClose;
  const busyRef = useRef(busy);
  busyRef.current = busy;

  useEffect(() => {
    if (!open) return;
    const before = document.activeElement as HTMLElement | null;
    const first = box.current?.querySelector<HTMLElement>(
      'input:not([disabled]), select, textarea, button:not([disabled]), [href]',
    );
    (first ?? box.current)?.focus();

    function onKey(e: KeyboardEvent) {
      if (e.key === 'Escape' && !busyRef.current) {
        e.preventDefault();
        closeRef.current();
      } else if (e.key === 'Tab' && box.current) {
        const items = [
          ...box.current.querySelectorAll<HTMLElement>('input, select, textarea, button, [href]'),
        ].filter((el) => !el.hasAttribute('disabled'));
        if (items.length === 0) {
          e.preventDefault();
          box.current.focus();
          return;
        }
        const firstEl = stopOf(items[0], items);
        const lastEl = stopOf(items[items.length - 1], items);
        // A button that was disabled while it worked has dropped the focus to the page.
        if (!box.current.contains(document.activeElement)) {
          e.preventDefault();
          (e.shiftKey ? lastEl : firstEl).focus();
          return;
        }
        // Text that took the focus when a step changed isn't one of the items, and comes before them.
        const active = document.activeElement as HTMLElement;
        const onItem = items.includes(active);
        const at = onItem ? stopOf(active, items) : active;
        if (e.shiftKey && (at === firstEl || !onItem)) {
          e.preventDefault();
          lastEl.focus();
        } else if (!e.shiftKey && at === lastEl) {
          e.preventDefault();
          firstEl.focus();
        }
      }
    }
    document.addEventListener('keydown', onKey);
    return () => {
      document.removeEventListener('keydown', onKey);
      before?.focus?.();
    };
  }, [open]);

  if (!open) return null;
  return (
    <div
      className={variant === 'sheet' ? 'dialog-backdrop sheet-backdrop' : 'dialog-backdrop'}
      onMouseDown={(e) => {
        if (e.target === e.currentTarget && !busy) onClose();
      }}
    >
      <div
        ref={box}
        className={variant === 'sheet' ? 'dialog sheet' : 'dialog'}
        role="dialog"
        aria-modal="true"
        aria-labelledby={titleId}
        tabIndex={-1}
      >
        <h2 id={titleId} className="dialog-title">
          {title}
        </h2>
        {children}
      </div>
    </div>
  );
}
