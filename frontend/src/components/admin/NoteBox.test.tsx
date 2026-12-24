import { render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { readdirSync, readFileSync } from 'node:fs';
import { useState } from 'react';
import { expect, it } from 'vitest';
import { NoteBox } from './NoteBox';

function Box() {
  const [text, setText] = useState('');
  return <NoteBox aria-label="Notes" value={text} onChange={(e) => setText(e.target.value)} />;
}

it('follows the text once there is some, and the page while it is empty', async () => {
  render(<Box />);
  const box = screen.getByLabelText('Notes');
  expect(box).not.toHaveAttribute('dir');
  await userEvent.type(box, 'خد');
  expect(box).toHaveAttribute('dir', 'auto');
  await userEvent.clear(box);
  expect(box).not.toHaveAttribute('dir');
  expect(box).toHaveClass('input');
});

it('is the box for everything that is typed into a visit, a reply or a report', () => {
  const plain = ['patients', 'portal', 'reports'].flatMap((folder) =>
    readdirSync(`src/screens/${folder}`)
      .filter((file) => /(?<!\.test)\.tsx$/.test(file))
      .filter((file) => readFileSync(`src/screens/${folder}/${file}`, 'utf8').includes('<textarea')),
  );
  // Why a patient's access was removed: it isn't about their care, and the patient never reads it.
  expect(plain).toEqual(['RemoveAccessDialog.tsx']);
});
