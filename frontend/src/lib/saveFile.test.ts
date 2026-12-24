import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import { saveFile } from './saveFile';

const create = vi.fn(() => 'blob:here');
const revoke = vi.fn();

beforeEach(() => {
  vi.useFakeTimers();
  vi.stubGlobal('URL', Object.assign(URL, { createObjectURL: create, revokeObjectURL: revoke }));
});
afterEach(() => {
  vi.useRealTimers();
  vi.unstubAllGlobals();
  vi.restoreAllMocks();
});

it('saves under the given name, and lets go of the file after a minute', () => {
  const saved: { href: string; name: string }[] = [];
  vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(function (this: HTMLAnchorElement) {
    saved.push({ href: this.href, name: this.download });
  });
  const blob = new Blob(['x']);

  saveFile(blob, 'carepath-visits-2026-12-24.pdf');

  expect(create).toHaveBeenCalledWith(blob);
  expect(saved).toEqual([{ href: 'blob:here', name: 'carepath-visits-2026-12-24.pdf' }]);
  expect(document.querySelector('a[download]')).toBeNull();
  vi.advanceTimersByTime(59_000);
  expect(revoke).not.toHaveBeenCalled();
  vi.advanceTimersByTime(1_000);
  expect(revoke).toHaveBeenCalledWith('blob:here');
});
