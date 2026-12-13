import { createContext, useCallback, useContext, useEffect, useMemo, useState, type ReactNode } from 'react';
import { api, ApiError } from '../api/client';
import type { Department, Permissions } from '../config/screens';

export interface Me {
  id: string;
  fullName: string;
  hospitalName: string;
  department: Department;
  departments: Department[];
  permissions: Permissions;
}

interface AuthState {
  me: Me | null;
  loading: boolean;
  login: (username: string, password: string) => Promise<Me>;
  logout: () => Promise<void>;
  switchDepartment: (department: Department) => Promise<void>;
}

const AuthContext = createContext<AuthState | null>(null);

export function AuthProvider({ children }: { children: ReactNode }) {
  const [me, setMe] = useState<Me | null>(null);
  const [loading, setLoading] = useState(true);

  const loadMe = useCallback(async () => {
    const m = await api<Me>('GET', '/api/v1/me');
    setMe(m);
    return m;
  }, []);

  useEffect(() => {
    loadMe()
      .catch((e) => {
        if (!(e instanceof ApiError && e.status === 401)) console.error(e);
        setMe(null);
      })
      .finally(() => setLoading(false));
  }, [loadMe]);

  const login = useCallback(async (username: string, password: string) => {
    await api<void>('POST', '/api/v1/auth/login', { username, password });
    return loadMe();
  }, [loadMe]);

  const logout = useCallback(async () => {
    await api<void>('POST', '/api/v1/auth/logout').catch(() => undefined);
    setMe(null);
  }, []);

  const switchDepartment = useCallback(async (department: Department) => {
    await api<void>('POST', '/api/v1/me/department', { department });
    await loadMe();
  }, [loadMe]);

  const value = useMemo(() => ({ me, loading, login, logout, switchDepartment }), [me, loading, login, logout, switchDepartment]);
  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>;
}

export function useAuth(): AuthState {
  const ctx = useContext(AuthContext);
  if (!ctx) throw new Error('useAuth outside AuthProvider');
  return ctx;
}
