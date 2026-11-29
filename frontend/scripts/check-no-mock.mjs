// Fails when the mock API reaches a production bundle (roadmap A9: mock mode must be impossible in prod).
import { readdirSync, readFileSync, statSync } from 'node:fs';
import { join } from 'node:path';

const MARKER = 'CAREPATH_MOCK_API';
const root = new URL('../dist/', import.meta.url).pathname;

function* files(dir) {
  for (const name of readdirSync(dir)) {
    const p = join(dir, name);
    if (statSync(p).isDirectory()) yield* files(p);
    else yield p;
  }
}

const hits = [...files(root)].filter((f) => /\.(js|html|css|map)$/.test(f) && readFileSync(f, 'utf8').includes(MARKER));
if (hits.length) {
  console.error(`Mock API found in the production bundle:\n  ${hits.join('\n  ')}`);
  process.exit(1);
}
console.log('check-no-mock: dist/ is clean.');
