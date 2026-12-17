import { useRef, type KeyboardEvent } from 'react';
import { useI18n } from '../../i18n/I18n';

export interface TabItem {
  id: string;
  label: string;
  count?: number;
}

/**
 * Status tabs with count chips. One tab is in the tab order (roving tabindex); arrow keys move
 * along the row in reading order, so in Arabic ArrowLeft goes to the next tab. Selecting follows
 * focus: these tabs filter a list and are cheap to switch.
 */
export function Tabs({
  items,
  value,
  onChange,
  label,
  controls,
}: {
  items: TabItem[];
  value: string;
  onChange: (id: string) => void;
  label: string;
  controls?: string;
}) {
  const { dir } = useI18n();
  const refs = useRef<Record<string, HTMLButtonElement | null>>({});

  function move(to: number) {
    const item = items[(to + items.length) % items.length];
    onChange(item.id);
    refs.current[item.id]?.focus();
  }

  function onKeyDown(e: KeyboardEvent<HTMLButtonElement>, index: number) {
    const next = dir === 'rtl' ? 'ArrowLeft' : 'ArrowRight';
    const prev = dir === 'rtl' ? 'ArrowRight' : 'ArrowLeft';
    if (e.key === next) move(index + 1);
    else if (e.key === prev) move(index - 1);
    else if (e.key === 'Home') move(0);
    else if (e.key === 'End') move(items.length - 1);
    else return;
    e.preventDefault();
  }

  return (
    <div className="tabs" role="tablist" aria-label={label}>
      {items.map((item, index) => {
        const selected = item.id === value;
        return (
          <button
            key={item.id}
            ref={(el) => {
              refs.current[item.id] = el;
            }}
            type="button"
            role="tab"
            id={`tab-${item.id}`}
            aria-selected={selected}
            aria-controls={controls}
            tabIndex={selected ? 0 : -1}
            className="tab"
            onClick={() => onChange(item.id)}
            onKeyDown={(e) => onKeyDown(e, index)}
          >
            <span>{item.label}</span>
            {item.count !== undefined && (
              <bdi className="tab-count num" dir="ltr">
                {item.count}
              </bdi>
            )}
          </button>
        );
      })}
    </div>
  );
}
