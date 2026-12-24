import type { ComponentProps } from 'react';

/**
 * A text box for what goes into a visit or an answer to one. Each line gets its own direction while it is
 * typed, as it will have once it is saved. An empty box keeps the page's, so the cursor starts where the
 * reader does.
 */
export function NoteBox(props: Omit<ComponentProps<'textarea'>, 'value' | 'dir'> & { value: string }) {
  return <textarea {...props} className="input" dir={props.value ? 'auto' : undefined} />;
}
