import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';

// The backend serves the SPA shell under a 'self'-only CSP (SecurityConfig). Anything the shell
// pulls from another origin — a font CDN, an analytics snippet — would be blocked in production.
describe('index.html under the shell CSP', () => {
  const html = readFileSync(resolve(__dirname, '../index.html'), 'utf8');

  it('loads nothing from another origin', () => {
    expect(html).not.toMatch(/(?:src|href)=["']?(?:https?:)?\/\//i);
  });

  it('has no inline scripts or <style> elements', () => {
    const inlineScripts = [...html.matchAll(/<script(?![^>]*\bsrc=)[^>]*>/gi)];
    expect(inlineScripts).toHaveLength(0);
    expect(html).not.toMatch(/<style[\s>]/i);
  });
});
