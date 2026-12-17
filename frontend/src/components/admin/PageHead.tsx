import type { ReactNode } from 'react';

/** Serif page title, a one-line intro, and the page's main action on the end side. */
export function PageHead({
  title,
  intro,
  action,
  above,
  meta,
}: {
  title: ReactNode;
  intro?: ReactNode;
  action?: ReactNode;
  /** A back link, say, over the title. */
  above?: ReactNode;
  /** A status tag beside the title. */
  meta?: ReactNode;
}) {
  return (
    <div className="page-head">
      {above && <div className="page-above">{above}</div>}
      <div className="page-head-row">
        <div className="page-head-text">
          <div className="page-title-row">
            <h1 className="page-title">{title}</h1>
            {meta}
          </div>
          {intro && <p className="page-intro">{intro}</p>}
        </div>
        {action && <div className="page-action">{action}</div>}
      </div>
    </div>
  );
}
