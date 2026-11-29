/// <reference types="vitest" />
import { defineConfig, loadEnv } from 'vite';
import react from '@vitejs/plugin-react';

// Keep in step with SecurityConfig.SHELL_CONTENT_SECURITY_POLICY on the backend.
export const SHELL_CONTENT_SECURITY_POLICY = [
  "default-src 'self'",
  "script-src 'self'",
  "style-src 'self'",
  "style-src-elem 'self'",
  "style-src-attr 'unsafe-inline'",
  "img-src 'self' data:",
  "font-src 'self'",
  "connect-src 'self'",
  "object-src 'none'",
  "base-uri 'self'",
  "form-action 'self'",
  "frame-ancestors 'none'",
].join('; ');

// Mock mode must be impossible in a production build (roadmap A9, legacy PR #121).
// `vite build` runs in production mode, so it refuses to start unless VITE_API_MODE=live.
export default defineConfig(({ command, mode }) => {
  const env = loadEnv(mode, process.cwd(), 'VITE_');
  const apiMode = env.VITE_API_MODE ?? 'mock';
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
      headers: { 'Content-Security-Policy': SHELL_CONTENT_SECURITY_POLICY },
    },
    test: {
      environment: 'jsdom',
      globals: true,
      setupFiles: ['./src/test-setup.ts'],
    },
  };
});
