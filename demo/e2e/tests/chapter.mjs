// Reads the steps and console lines of the presentation chapter at test time, so that chapter and tests cannot drift
// apart (NFR-008).
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';

const CHAPTER = resolve(import.meta.dirname, '../../../docs/praesentation/07-live-demo.md');

/** The steps of the chapter: number, title and the js code blocks, each as its list of code lines. */
export function chapterSteps() {
  const sections = readFileSync(CHAPTER, 'utf8').split(/^## /m);
  return sections.flatMap((section) => {
    const heading = /^Schritt (\d+): (.+)$/m.exec(section);
    if (!heading) return [];
    const blocks = [...section.matchAll(/^```js\n([\s\S]*?)^```$/gm)]
      .map((match) => match[1].split('\n').filter((line) => line.trim() && !line.trim().startsWith('//')));
    return [{ number: Number(heading[1]), title: heading[2].trim(), blocks }];
  });
}

/** The console lines of the only code block of a step. */
export function consoleLines(step) {
  const found = chapterSteps().find((entry) => entry.number === step);
  if (found?.blocks.length !== 1) throw new Error(`Step ${step} of the chapter has no single code block.`);
  return found.blocks[0];
}

/**
 * Runs lines like the console of the developer tools: top-level await is allowed and the value of the last line is the
 * result. Every line has to be a complete statement, as in the chapter.
 *
 * Only addition: while the lines run, fetch also reads a copy of every response body. Without it the browser never hands
 * a body that a line ignores (as in step 4) to the recording, and the token search would miss it.
 */
export function runInConsole(page, lines) {
  const last = lines.at(-1).replace(/;\s*$/, '');
  return page.evaluate(`(async () => {
const original = window.fetch;
window.fetch = async (...args) => {
  const response = await original(...args);
  await response.clone().text();
  return response;
};
try {
${lines.slice(0, -1).join('\n')}
return (${last});
} finally {
  window.fetch = original;
}
})()`);
}
