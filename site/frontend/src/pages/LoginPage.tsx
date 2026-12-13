import { useState, type FormEvent } from 'react';
import { ApiError } from '../api/client';
import { useAuth } from '../auth/AuthContext';
import { t } from '../i18n/messages';

export function LoginPage() {
  const { login } = useAuth();
  const [username, setUsername] = useState('');
  const [password, setPassword] = useState('');
  const [error, setError] = useState('');
  const [busy, setBusy] = useState(false);

  async function submit(e: FormEvent) {
    e.preventDefault();
    setBusy(true);
    setError('');
    try {
      // On success the app switches to the signed-in routes, and /login forwards to the picker or home.
      await login(username.trim(), password);
    } catch (err) {
      setError(err instanceof ApiError ? (err.status === 429 ? t('login.rateLimited') : t('login.error')) : t('login.offline'));
    } finally {
      setBusy(false);
    }
  }

  return (
    <main className="cp-auth">
      <span className="cp-brand" dir="ltr">CarePath</span>
      <h1 className="cp-h1">{t('login.title')}</h1>
      <p className="cp-muted">{t('login.sub')}</p>
      <form onSubmit={submit} noValidate className="cp-form">
        <label htmlFor="u">{t('login.username')}</label>
        <input id="u" className="cp-input" dir="ltr" autoComplete="username" value={username} onChange={(e) => setUsername(e.target.value)} required maxLength={64} />
        <label htmlFor="p">{t('login.password')}</label>
        <input id="p" className="cp-input" dir="ltr" type="password" autoComplete="current-password" value={password} onChange={(e) => setPassword(e.target.value)} required maxLength={128} />
        <div aria-live="polite">{error && <p className="cp-alert" role="alert">{error}</p>}</div>
        <button type="submit" className="cp-btn cp-btn-block" disabled={busy || !username || !password}>
          {busy ? t('login.busy') : t('login.submit')}
        </button>
      </form>
    </main>
  );
}
