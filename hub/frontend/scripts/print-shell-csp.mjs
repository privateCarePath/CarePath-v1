// Prints the shell CSP that `vite preview` sends, for the production web server
// (deploy/server). It reads vite.config.ts, which takes the policy from
// src/shellCsp.ts, so the deployed header can't drift from the one the tests pin.
// The Turnstile origin is included only when VITE_TURNSTILE_SITE_KEY is set,
// exactly as for the build.
import { loadConfigFromFile } from 'vite';

const loaded = await loadConfigFromFile({ command: 'serve', mode: 'production', isPreview: true });
const csp = loaded?.config.preview?.headers?.['Content-Security-Policy'];
if (typeof csp !== 'string' || !csp.startsWith("default-src 'self'")) {
  console.error('Could not read the shell CSP from vite.config.ts (preview.headers).');
  process.exit(1);
}
process.stdout.write(csp);
