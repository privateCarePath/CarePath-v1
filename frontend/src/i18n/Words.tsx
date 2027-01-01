import { Fragment, type ReactNode } from 'react';
import { useI18n } from './I18n';
import type { MessageKey } from './messages';

/**
 * A sentence with names in it. Each is isolated in its own direction, so a name in the other script keeps
 * its place. (`T` is for codes and times, which always read left to right.)
 */
export function Words({ k, names }: { k: MessageKey; names: Record<string, ReactNode> }) {
  const { t } = useI18n();
  return (
    <>
      {t(k)
        .split(/(\{\w+\})/g)
        .map((part, i) => {
          const name = /^\{(\w+)\}$/.exec(part)?.[1];
          return name && name in names ? <bdi key={i}>{names[name]}</bdi> : <Fragment key={i}>{part}</Fragment>;
        })}
    </>
  );
}
