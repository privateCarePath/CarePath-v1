import { useEffect, useState } from 'react';
import { api } from '../api/client';
import type { Ward } from '../api/types';

const KEY = 'cp.ward';

function remembered(): string | null {
  try { return localStorage.getItem(KEY); } catch { return null; }
}

/** Ward buttons; the last choice is remembered on this device so nurses land on their ward. */
export function WardPicker({ value, onChange }: { value: string | null; onChange: (id: string) => void }) {
  const [wards, setWards] = useState<Ward[] | null>(null);
  const [error, setError] = useState(false);
  useEffect(() => {
    api<Ward[]>('GET', '/api/v1/wards').then((w) => {
      setWards(w);
      if (!value && w.length) {
        const saved = remembered();
        onChange(w.some((x) => x.id === saved) ? saved! : w[0].id);
      }
    }).catch(() => setError(true));
  // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);
  function pick(id: string) {
    try { localStorage.setItem(KEY, id); } catch { /* storage unavailable */ }
    onChange(id);
  }
  if (error) return <p className="cp-alert" role="alert">معرفناش نحمّل الأقسام.</p>;
  if (!wards) return <p role="status">جاري التحميل…</p>;
  return (
    <div className="cp-segmented" role="radiogroup" aria-label="القسم">
      {wards.map((w) => (
        <button key={w.id} type="button" role="radio" aria-checked={value === w.id} className={value === w.id ? 'is-active' : ''} onClick={() => pick(w.id)}>
          {w.name}
        </button>
      ))}
    </div>
  );
}
