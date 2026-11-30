/// <reference types="vitest" />
import { defineConfig, loadEnv } from 'vite';
import react from '@vitejs/plugin-react';
import { shellContentSecurityPolicy } from './src/shellCsp';

export { SHELL_CONTENT_SECURITY_POLICY } from './src/shellCsp';

// Mock mode must be impossible in a production build (roadmap A9, legacy PR #121).
// `vite build` runs in production mode, so it refuses to start unless VITE_API_MODE=live.
export default defineConfig(({ command, mode }) => {
  const env = loadEnv(mode, process.cwd(), 'VITE_');
  const apiMode = env.VITE_API_MODE ?? 'mock';
  // A build with a Turnstile site key is served with TURNSTILE_ENABLED=true, i.e. the wider policy.
  const turnstile = Boolean(env.VITE_TURNSTILE_SITE_KEY?.trim());
  if (command === 'build' && mode === 'production' && apiMode !== 'live') {
    throw new Error(
      `Refusing to build: production builds need VITE_API_MODE=live (got "${apiMode}").`,
    );
  }
  return {
    plugins: [react()],
    build: {
      // Never inline assets as data: URIs. The shell CSP's font-src 'self' blocks them, and
      // small font subsets fall under Vite's default 4 KB inline limit.
      assetsInlineLimit: 0,
    },
    server: {
      proxy: { '/api': 'http://localhost:8080' },
    },
    // `npm run preview` serves the production build under the same CSP the backend sends for
    // the SPA shell, so a violation shows up before deploy. (The dev server can't: HMR needs
    // inline scripts.)
    preview: {
      proxy: { '/api': 'http://localhost:8080' },
      headers: { 'Content-Security-Policy': shellContentSecurityPolicy(turnstile) },
    },
    test: {
      environment: 'jsdom',
      globals: true,
      setupFiles: ['./src/test-setup.ts'],
    },
  };
});
