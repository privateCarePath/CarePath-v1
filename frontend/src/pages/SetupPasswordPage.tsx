import { useState, type FormEvent } from 'react';
import { Link } from 'react-router-dom';
import { api, ApiError } from '../api/client';

/** Reads the one-time token from the link's #token=… part, which browsers never send to servers or logs. */
function tokenFromLink(): string {
  const hash = new URLSearchParams(window.location.hash.replace(/^#/, ''));
  return hash.get('token') ?? new URLSearchParams(window.location.search).get('token') ?? '';
}

export function SetupPasswordPage() {
  const [token] = useState(tokenFromLink);
  const [password, setPassword] = useState('');
  const [again, setAgain] = useState('');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const [done, setDone] = useState(false);
  const strong = password.length >= 10 && /[A-Za-z؀-ۿ]/.test(password) && /\d/.test(password);
  const same = password === again;

  async function submit(e: FormEvent) {
    e.preventDefault();
    if (!strong || !same) return;
    setBusy(true);
    setError('');
    try {
      await api('POST', '/api/v1/auth/password/setup', { token, newPassword: password });
      window.history.replaceState(null, '', '/setup-password');
      setDone(true);
    } catch (err) {
      setError(err instanceof ApiError && err.status === 401
        ? 'الرابط ده انتهى أو اتستخدم قبل كده. اطلب رابط جديد من مدير النظام.'
        : 'معرفناش نحفظ كلمة السر. جرّب تاني.');
    } finally {
      setBusy(false);
    }
  }

  return (
    <main className="cp-auth">
      <span className="cp-brand" dir="ltr">CarePath</span>
      <h1 className="cp-h1">كلمة السر</h1>
      {done ? (
        <div className="cp-stack">
          <p className="cp-success" role="status">اتحفظت. تقدر تسجّل دخول دلوقتي.</p>
          <Link to="/login" className="cp-btn cp-btn-block">تسجيل الدخول</Link>
        </div>
      ) : !token ? (
        <p className="cp-alert" role="alert">الرابط ناقص. افتح الرابط اللي وصلك من مدير النظام كامل.</p>
      ) : (
        <form onSubmit={submit} noValidate className="cp-form">
          <p className="cp-muted">اختار كلمة سر 10 حروف على الأقل، فيها حروف وأرقام. الرابط ده بيشتغل مرة واحدة بس.</p>
          <label htmlFor="np">كلمة السر الجديدة</label>
          <input id="np" className="cp-input" dir="ltr" type="password" autoComplete="new-password" value={password}
            onChange={(e) => setPassword(e.target.value)} maxLength={128} aria-describedby="np-rule" />
          <span id="np-rule" className={password && !strong ? 'cp-field-error' : 'cp-muted'}>10 حروف على الأقل، حروف وأرقام</span>
          <label htmlFor="np2">اكتبها تاني</label>
          <input id="np2" className="cp-input" dir="ltr" type="password" autoComplete="new-password" value={again}
            onChange={(e) => setAgain(e.target.value)} maxLength={128} />
          {again && !same && <span className="cp-field-error">الاتنين مش زي بعض</span>}
          <div aria-live="polite">{error && <p className="cp-alert" role="alert">{error}</p>}</div>
          <button type="submit" className="cp-btn cp-btn-block" disabled={busy || !strong || !same}>{busy ? 'جاري الحفظ…' : 'حفظ كلمة السر'}</button>
        </form>
      )}
    </main>
  );
}
