import { useRef, type KeyboardEvent, type ReactNode } from 'react';

export interface TabDef { id: string; label: ReactNode }

/** Accessible tabs: arrow keys move between tabs (right-to-left aware), the panel is labelled by its tab. */
export function Tabs({ tabs, value, onChange, label }: { tabs: TabDef[]; value: string; onChange: (id: string) => void; label: string }) {
  const refs = useRef<(HTMLButtonElement | null)[]>([]);
  function onKey(e: KeyboardEvent, i: number) {
    const rtl = document.dir === 'rtl' || document.documentElement.dir === 'rtl';
    const next = e.key === (rtl ? 'ArrowLeft' : 'ArrowRight') ? 1 : e.key === (rtl ? 'ArrowRight' : 'ArrowLeft') ? -1 : 0;
    if (!next) return;
    e.preventDefault();
    const j = (i + next + tabs.length) % tabs.length;
    onChange(tabs[j].id);
    refs.current[j]?.focus();
  }
  return (
    <div role="tablist" aria-label={label} className="cp-tabs">
      {tabs.map((t, i) => (
        <button key={t.id} ref={(el) => { refs.current[i] = el; }} role="tab" type="button" id={'tab-' + t.id}
          aria-selected={value === t.id} aria-controls={'panel-' + t.id} tabIndex={value === t.id ? 0 : -1}
          className={value === t.id ? 'cp-tab is-active' : 'cp-tab'} onClick={() => onChange(t.id)} onKeyDown={(e) => onKey(e, i)}>
          {t.label}
        </button>
      ))}
    </div>
  );
}

export function TabPanel({ id, children }: { id: string; children: ReactNode }) {
  return <div role="tabpanel" id={'panel-' + id} aria-labelledby={'tab-' + id} className="cp-tabpanel">{children}</div>;
}
