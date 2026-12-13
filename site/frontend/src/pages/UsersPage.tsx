import { useCallback, useEffect, useState, type FormEvent } from 'react';
import { api, errorText } from '../api/client';
import type { Page } from '../api/types';
import { useAuth } from '../auth/AuthContext';
import { can, departmentName, type Department } from '../config/screens';
import { formatDateTime } from '../utils/format';

interface UserRow { id: string; username: string; fullName: string; departments: Department[]; status: string; locked: boolean; lastLoginAt: string | null }
interface Created { user: UserRow; setupToken: string }

const DEPARTMENTS: Department[] = ['RECEPTION', 'DOCTOR', 'NURSE', 'LAB', 'PHARMACY', 'FINANCE', 'OUTPATIENT', 'ADMIN'];

export function setupLink(token: string): string {
  return `${window.location.origin}/setup-password#token=${token}`;
}

export function UsersPage() {
  const { me } = useAuth();
  const [rows, setRows] = useState<UserRow[] | null>(null);
  const [adding, setAdding] = useState(false);
  const [link, setLink] = useState<{ who: string; url: string } | null>(null);
  const [error, setError] = useState('');
  const load = useCallback(() => {
    api<Page<UserRow>>('GET', '/api/v1/admin/users?size=100').then((p) => setRows(p.items)).catch(() => setError('معرفناش نحمّل المستخدمين.'));
  }, []);
  useEffect(load, [load]);
  if (!me) return null;
  const canEdit = can(me.permissions, 'USERS', 'EDIT');
  const canApprove = can(me.permissions, 'USERS', 'APPROVE');

  async function act(u: UserRow, action: 'unlock' | 'setup-link') {
    setError('');
    try {
      if (action === 'setup-link') {
        const r = await api<Created>('POST', `/api/v1/admin/users/${u.id}/setup-link`);
        setLink({ who: u.fullName, url: setupLink(r.setupToken) });
      } else {
        await api('POST', `/api/v1/admin/users/${u.id}/unlock`);
      }
      load();
    } catch (err) {
      setError(errorText(err, 'معرفناش نكمّل.'));
    }
  }

  return (
    <section className="cp-page">
      <div className="cp-page-head">
        <div>
          <h1 className="cp-h1">المستخدمين</h1>
          <p className="cp-muted">كل موظف له اسم دخول خاص بيه. الموظف بيختار كلمة السر بنفسه من رابط بيشتغل مرة واحدة.</p>
        </div>
        {canEdit && !adding && <button type="button" className="cp-btn" onClick={() => { setAdding(true); setLink(null); }}>+ مستخدم جديد</button>}
      </div>
      {error && <p className="cp-alert" role="alert">{error}</p>}
      {link && <LinkPanel who={link.who} url={link.url} onClose={() => setLink(null)} />}
      {adding && <NewUserForm onCancel={() => setAdding(false)} onCreated={(c) => { setAdding(false); setLink({ who: c.user.fullName, url: setupLink(c.setupToken) }); load(); }} />}
      <table className="cp-table">
        <thead><tr><th scope="col">الاسم</th><th scope="col">اسم الدخول</th><th scope="col">الأقسام</th><th scope="col">آخر دخول</th><th scope="col"><span className="cp-sr">إجراء</span></th></tr></thead>
        <tbody>
          {rows?.map((u) => (
            <tr key={u.id}>
              <td>{u.fullName}{u.locked && <span className="cp-tag is-critical">مقفول</span>}</td>
              <td><bdi dir="ltr">{u.username}</bdi></td>
              <td>{u.departments.map(departmentName).join('، ')}</td>
              <td>{u.lastLoginAt ? formatDateTime(u.lastLoginAt) : <span className="cp-muted">لسه ما دخلش</span>}</td>
              <td><div className="cp-actions cp-actions-tight">
                {canApprove && u.locked && <button type="button" className="cp-btn cp-btn-secondary" onClick={() => void act(u, 'unlock')}>فك القفل</button>}
                {canApprove && <button type="button" className="cp-link" onClick={() => void act(u, 'setup-link')}>رابط كلمة سر جديد</button>}
              </div></td>
            </tr>
          ))}
        </tbody>
      </table>
    </section>
  );
}

function LinkPanel({ who, url, onClose }: { who: string; url: string; onClose: () => void }) {
  const [copied, setCopied] = useState(false);
  async function copy() {
    try {
      await navigator.clipboard.writeText(url);
      setCopied(true);
    } catch {
      setCopied(false);
    }
  }
  return (
    <div className="cp-panel cp-stack" role="status">
      <strong>رابط كلمة السر لـ {who}</strong>
      <p className="cp-muted">ابعته للموظف بنفسه. بيشتغل مرة واحدة خلال 24 ساعة، ومش هيظهر تاني بعد ما تقفل الرسالة دي.</p>
      <input className="cp-input" dir="ltr" readOnly value={url} aria-label="رابط كلمة السر" onFocus={(e) => e.currentTarget.select()} />
      <div className="cp-actions">
        <button type="button" className="cp-btn" onClick={() => void copy()}>{copied ? 'اتنسخ' : 'نسخ الرابط'}</button>
        <button type="button" className="cp-link" onClick={onClose}>تمام</button>
      </div>
    </div>
  );
}

export function NewUserForm({ onCreated, onCancel }: { onCreated: (c: Created) => void; onCancel: () => void }) {
  const [username, setUsername] = useState('');
  const [fullName, setFullName] = useState('');
  const [departments, setDepartments] = useState<Department[]>([]);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const validName = /^[a-z0-9._-]{3,64}$/.test(username);
  const ready = validName && fullName.trim() && departments.length > 0;

  async function submit(e: FormEvent) {
    e.preventDefault();
    if (!ready) return;
    setBusy(true);
    setError('');
    try {
      onCreated(await api<Created>('POST', '/api/v1/admin/users', { username, fullName: fullName.trim(), departments }));
    } catch (err) {
      setError(errorText(err, 'معرفناش نضيف المستخدم.'));
    } finally {
      setBusy(false);
    }
  }

  return (
    <form onSubmit={submit} noValidate className="cp-panel cp-stack" aria-label="مستخدم جديد">
      <h2 className="cp-h2">مستخدم جديد</h2>
      <div className="cp-grid-fields">
        <div className="cp-stack"><label htmlFor="nu-full" className="cp-label">الاسم بالكامل</label>
          <input id="nu-full" className="cp-input" value={fullName} onChange={(e) => setFullName(e.target.value)} maxLength={200} /></div>
        <div className="cp-stack"><label htmlFor="nu-user" className="cp-label">اسم الدخول</label>
          <input id="nu-user" className="cp-input" dir="ltr" value={username} onChange={(e) => setUsername(e.target.value.toLowerCase().trim())} maxLength={64}
            placeholder="mona.adel" aria-describedby="nu-user-rule" />
          <span id="nu-user-rule" className={username && !validName ? 'cp-field-error' : 'cp-muted'}>حروف إنجليزي صغيرة وأرقام و . _ - (3 على الأقل)</span></div>
      </div>
      <fieldset className="cp-fieldset">
        <legend className="cp-label">الأقسام اللي يشتغل فيها</legend>
        <div className="cp-checks">
          {DEPARTMENTS.map((d) => (
            <label key={d} className={departments.includes(d) ? 'cp-check is-checked' : 'cp-check'}>
              <input type="checkbox" checked={departments.includes(d)}
                onChange={() => setDepartments((x) => (x.includes(d) ? x.filter((y) => y !== d) : [...x, d]))} />
              <span>{departmentName(d)}</span>
            </label>
          ))}
        </div>
      </fieldset>
      {error && <p className="cp-alert" role="alert">{error}</p>}
      <div className="cp-actions">
        <button type="submit" className="cp-btn" disabled={busy || !ready}>{busy ? 'جاري الإضافة…' : 'إضافة وعمل رابط كلمة السر'}</button>
        <button type="button" className="cp-link" onClick={onCancel}>رجوع</button>
      </div>
    </form>
  );
}
