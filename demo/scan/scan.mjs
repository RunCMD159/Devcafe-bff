// Part "scan" of the gate: osv-scanner, Gitleaks and self tests side by side (NFR-012, NFR-017).
// Results are deliberately not cached: new vulnerabilities shall show up immediately.
import { readdirSync, readFileSync } from 'node:fs';
import { join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { findings, rate, covers, onlyInBaseImage, checkExceptions } from './evaluation.mjs';
import { checkWorkingTree, checkDockerfile, checkImage, checkSources, checkHistory, start } from './runner.mjs';
import { findImages, findSources } from './targets.mjs';

// At most three containers at the same time (machine with about 8 GB). The self tests occupy one slot because they
// start their containers one after the other.
const CONCURRENCY = 3;

const here = fileURLToPath(new URL('.', import.meta.url));
const root = join(here, '..', '..');

async function selfTests() {
  const tests = readdirSync(join(here, 'tests')).filter((n) => n.endsWith('.test.mjs')).map((n) => join(here, 'tests', n));
  if (tests.length === 0) return { errors: ['No self tests found.'] };
  const env = { ...process.env };
  delete env.NODE_TEST_CONTEXT;
  const run = await start(process.execPath, ['--test', '--test-concurrency=1', '--test-reporter=tap', ...tests], { env });
  const count = (name) => Number(new RegExp(`^# ${name} (\\d+)`, 'm').exec(run.stdout)?.[1]);
  const good = run.code === 0 && count('pass') > 0 && count('fail') === 0 && count('skipped') === 0;
  return {
    info: `${count('pass')} of ${count('tests')} tests passed`,
    errors: good ? [] : ['Self tests failed:', run.stdout, run.stderr],
  };
}

async function runParallel(jobs) {
  const open = [...jobs];
  await Promise.all(Array.from({ length: CONCURRENCY }, async () => {
    for (let a = open.shift(); a; a = open.shift()) {
      const started = Date.now();
      try {
        a.result = await a.work();
      } catch (e) {
        a.result = { errors: [e.message] };
      }
      a.seconds = (Date.now() - started) / 1000;
      console.log(`  ${a.result.errors.length ? 'ERROR' : 'done'}  ${a.name} (${a.seconds.toFixed(1)} s)`);
    }
  }));
}

const short = (ref) => ref.replace(/@sha256:([0-9a-f]{12})[0-9a-f]+$/, '@sha256:$1…');

function formatLine(b) {
  const value = b.score === null ? 'unrated' : `CVSS ${b.score.toFixed(1)}`;
  const ids = [...b.ids, ...b.also.filter((a) => !b.ids.includes(a))].join(', ');
  return `  ${b.package} ${b.version} | ${ids} | ${value} | fixed in: ${b.fixed.join(', ') || 'unknown'} | ${b.source}`;
}

const errors = [];
const exceptionFile = checkExceptions(readFileSync(join(here, 'exceptions.json'), 'utf8'), new Date().toISOString().slice(0, 10));
const sources = findSources(root);
const images = findImages(root);
errors.push(...exceptionFile.errors, ...sources.errors, ...images.errors);

const imageJob = (kind, i) => ({ name: `${kind} ${short(i.ref)}`, origin: `${short(i.ref)} (${i.files.join(', ')})`, work: () => checkImage(i.ref) });
// Blocking: what actually runs, plus SBOMs and lockfiles.
const scans = [
  ...images.toBuild.map((b) => ({ name: `Final image from ${b.file}`, origin: `final image from ${b.file}`, work: () => checkDockerfile(root, b) })),
  ...images.final.map((i) => imageJob('Final image', i)),
  ...(sources.sources.length ? [{ name: `SBOMs and lockfiles (${sources.sources.length})`, work: () => checkSources(root, sources.sources) }] : []),
];
// For information only. Failed runs still count as errors.
const baseScans = images.base.map((i) => imageJob('Base/build image (information only)', i));
const jobs = [
  { name: 'Self tests', work: selfTests },
  ...scans,
  ...baseScans,
  { name: 'Gitleaks Git history', work: () => checkHistory(root) },
  { name: 'Gitleaks working directory', work: () => checkWorkingTree(root) },
];
await runParallel(jobs);

for (const a of jobs) {
  if (a.result.info) console.log(`${a.name}: ${a.result.info}`);
  if (a.result.errors.length) errors.push(`${a.name}: ${a.result.errors.join('\n')}`);
}

// Also evaluate reports of failed runs: a partial result shall show its findings.
const findingsOf = (list) => list.flatMap((s) => (s.result.json
  ? findings(s.result.json, s.origin).map((b) => ({ ...b, source: b.source.replace(/^\/input\//, '') }))
  : []));
const all = findingsOf(scans);
const { blocking, excepted, otherRedHat, low } = rate(all, exceptionFile.exceptions);
const onlyBase = onlyInBaseImage(findingsOf(baseScans), all);

const sections = [
  ['Information: only in the base/build image, not in the final image (does not block)', onlyBase],
  ['Information, below the threshold', low],
  ['other Red Hat version, no newer fix for the installed EL version (does not block)', otherRedHat],
  ['Covered by an exception', excepted],
  ['BLOCKING (high, critical or unrated)', blocking],
];
for (const [title, list] of sections) {
  if (list.length) console.log(`\n${title}: ${list.length}\n${list.map(formatLine).join('\n')}`);
}
if (images.final.some((i) => i.built)) {
  console.log('\nNote: images built with Compose are checked as they are locally. The scan does not detect whether they are outdated.');
}
for (const a of exceptionFile.exceptions.filter((a) => !all.some((b) => covers(a, b)))) {
  console.log(`Note: exception ${a.id} (${a.package}) matches no finding and can be removed.`);
}
if (errors.length) console.error(`\nErrors in the scan:\n${errors.map((f) => `- ${f}`).join('\n')}`);
console.log(`\nScan: ${blocking.length} blocking, ${low.length} lower, ${otherRedHat.length} other Red Hat version, ${onlyBase.length} only in the base image, ${excepted.length} excepted, ${errors.length} errors.`);
process.exitCode = blocking.length || errors.length ? 1 : 0;
