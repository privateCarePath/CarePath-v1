import { NavLink, Outlet, useNavigate } from 'react-router-dom';
import { useAuth } from '../auth/AuthContext';
import { departmentName, menuFor } from '../config/screens';
import { t } from '../i18n/messages';

export function AppShell() {
  const { me, logout } = useAuth();
  const navigate = useNavigate();
  if (!me) return null;
  const menu = menuFor(me.permissions);
  return (
    <div className="cp-app">
      <header className="cp-top">
        <span className="cp-brand" dir="ltr">CarePath</span>
        <span className="cp-hospital">{me.hospitalName}</span>
        <div className="cp-top-end">
          <span className="cp-chip">{departmentName(me.department)}</span>
          <span>{me.fullName}</span>
          {me.departments.length > 1 && (
            <button type="button" className="cp-link" onClick={() => navigate('/departments')}>{t('shell.switch')}</button>
          )}
          <button type="button" className="cp-link" onClick={() => void logout()}>{t('shell.logout')}</button>
        </div>
      </header>
      <div className="cp-body">
        <nav className="cp-nav" aria-label={t('shell.menu')}>
          {menu.map((s) => (
            <NavLink key={s.code} to={s.path} end={s.path === '/'} className={({ isActive }) => (isActive ? 'cp-nav-item is-active' : 'cp-nav-item')}>
              {s.nameAr}
            </NavLink>
          ))}
        </nav>
        <main className="cp-main" id="main">
          <Outlet />
        </main>
      </div>
    </div>
  );
}
