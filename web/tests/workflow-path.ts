import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');

export function workflowPath(job: 'ci' | 'release') {
  return fs.existsSync(path.join(root, '.github/workflows', `${job}.yml`))
    ? path.join(root, '.github/workflows', `${job}.yml`)
    : path.join(root, '../.github/workflows', `web-${job}.yml`);
}
