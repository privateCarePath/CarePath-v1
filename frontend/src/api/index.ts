import { liveApi } from './live';
import { mockApi } from './mock';
import type { AuthApi } from './types';

export * from './types';

// VITE_API_MODE is replaced at build time, so a live build drops the mock branch entirely.
export const isMockMode = import.meta.env.VITE_API_MODE !== 'live';

if (import.meta.env.PROD && isMockMode) {
  throw new Error('Mock API in a production build');
}

export const api: AuthApi = isMockMode ? mockApi : liveApi;
