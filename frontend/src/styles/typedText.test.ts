import { readFileSync } from 'node:fs';
import { describe, expect, it } from 'vitest';

// jsdom doesn't lay text out, so this holds the rules that were measured in a real browser: with one
// direction for a whole note, an Arabic dose under an English line showed the wrong drug first.
const css = readFileSync('src/styles/admin.css', 'utf8');
const rule = (selector: string) =>
  [...css.matchAll(/([^{}]+)\{([^}]*)\}/g)]
    .filter(([, selectors]) => selectors.replace(/\/\*.*?\*\//gs, '').split(',').some((s) => s.trim() === selector))
    .map(([, , body]) => body)
    .join(' ');

describe('each line of what people typed has its own direction', () => {
  it.each(['.visit-diagnosis > bdi', '.visit-notes > bdi', '.visit-reason > bdi'])('%s', (selector) => {
    expect(rule(selector)).toContain('unicode-bidi: plaintext');
  });
});
