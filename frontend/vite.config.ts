/// <reference types="vitest" />
import { defineConfig, loadEnv } from 'vite';
import react from '@vitejs/plugin-react';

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
    server: {
      proxy: { '/api': 'http://localhost:8080' },
    },
    test: {
      environment: 'jsdom',
      globals: true,
      setupFiles: ['./src/test-setup.ts'],
    },
  };
});
