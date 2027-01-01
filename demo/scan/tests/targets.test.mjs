// Offline tests: what the scan checks (SBOMs, lockfiles, images).
import test from 'node:test';
import assert from 'node:assert/strict';
import { mkdtempSync, mkdirSync, rmSync, utimesSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { dirname, join } from 'node:path';
import { findImages, findSources } from '../targets.mjs';

const D = `sha256:${'a'.repeat(64)}`;

function project(t, files) {
  const root = mkdtempSync(join(tmpdir(), 'targets-'));
  t.after(() => rmSync(root, { recursive: true, force: true }));
  for (const [path, content] of Object.entries(files)) {
    mkdirSync(dirname(join(root, path)), { recursive: true });
    writeFileSync(join(root, path), content);
  }
  return root;
}

test('NFR-017: an image without digest is an error', (t) => {
  for (const [file, content] of [
    ['demo/a/Dockerfile', 'FROM nginx:1.30\n'],
    ['demo/a/Dockerfile', `FROM a@${D}\nCOPY --from=busybox /a /b\n`],
    ['demo/a/Dockerfile', `# syntax=docker/dockerfile:1\nFROM a@${D}\n`],
    ['demo/a/Dockerfile', `FROM a@${D}\nRUN --mount=type=bind,from=busybox,target=/x true\n`],
    ['demo/a/Dockerfile', 'ARG BASE\nFROM ${BASE}\n'],
    ['demo/compose.yaml', 'services:\n  x:\n    image: redis:7\n'],
    ['demo/compose.yaml', 'services:\n  x: { image: "redis:7" }\n'],
    ['demo/compose.yaml', `services:\n  x:\n    image: \${IMG:-a@${D}}\n`],
    ['demo/a/Dockerfile', 'FROM nginx@sha256:abc\n'],
  ]) {
    assert.ok(findImages(project(t, { [file]: content })).errors.length > 0, content);
  }
});

test('NFR-017: final images, base images and Dockerfiles to build oneself are distinguished', (t) => {
  const root = project(t, {
    'demo/a/Dockerfile': `ARG V=nginx@${D}\nFROM --platform=linux/amd64 \${V} AS build\nFROM scratch\nCOPY --from=build /a /b\nCOPY --from=0 /a /b\nFROM build\n`,
    'demo/images/kc.Dockerfile': `FROM jdk@${D} AS build\nFROM \\\n  quay.io/keycloak/keycloak:26@${D}\nCOPY --from=build /a /b\n`,
    'demo/compose.yaml': `services:\n  gateway:\n    image: nginx@${D} # comment\n  kc:\n    build:\n      context: ./images\n      dockerfile: kc.Dockerfile\n    image: devcafe/kc:local\n  kc2:\n    image: devcafe/kc:local\n`,
    'demo/scan/test-data/Dockerfile': 'FROM without:digest\n',
    'demo/e2e/node_modules/x/Dockerfile': 'FROM without:digest\n',
  });
  const { final, base, toBuild, errors } = findImages(root);
  assert.deepEqual(errors, []);
  assert.deepEqual(final.map((i) => [i.ref, i.built]).sort(), [['devcafe/kc:local', true], [`nginx@${D}`, false]]);
  // nginx is used directly and therefore counts as final image, not a second time as base.
  assert.deepEqual(base.map((i) => i.ref).sort(), [`jdk@${D}`, `quay.io/keycloak/keycloak:26@${D}`]);
  assert.deepEqual(toBuild, [{ file: 'demo/a/Dockerfile', context: 'demo/a', required: [`nginx@${D}`] }]);
});

test('NFR-017: a "build:" that cannot be resolved is an error', (t) => {
  for (const block of [
    'build: ./a', 'build: ./missing\n    image: x:local', 'build:\n      dockerfile_inline: FROM x\n    image: x:local',
    'build: ${PLACE}\n    image: x:local', 'build: { context: ./a }\n    image: x:local',
  ]) {
    const root = project(t, { 'demo/a/Dockerfile': `FROM a@${D}\n`, 'demo/compose.yaml': `services:\n  x:\n    ${block}\n` });
    assert.ok(findImages(root).errors.length > 0, block);
  }
});

test('NFR-017: not a single image is an error', (t) => {
  assert.ok(findImages(project(t, { 'demo/x.txt': '' })).errors.length);
});

const base = {
  'pom.xml': '<project><modules><module>bff</module><module>api</module></modules></project>',
  'bff/pom.xml': '<p/>',
  'api/pom.xml': '<p/>',
  'bff/target/bom.json': '{}',
  'api/target/bom.json': '{}',
  'tools/presentation/pnpm-lock.yaml': '',
};
const without = (...paths) => Object.fromEntries(Object.entries(base).filter(([p]) => !paths.includes(p)));

test('NFR-017: SBOMs per module and lockfiles are found', (t) => {
  const { sources, errors } = findSources(project(t, base));
  assert.deepEqual(errors, []);
  assert.deepEqual(sources, ['bff/target/bom.json', 'api/target/bom.json', 'tools/presentation/pnpm-lock.yaml']);
});

test('NFR-017: a missing SBOM is an error with a hint at the part java', (t) => {
  assert.match(findSources(project(t, without('api/target/bom.json'))).errors.join(), /api\/target\/bom\.json.*gate\.sh java/);
});

test('NFR-017: an outdated SBOM is an error', (t) => {
  const root = project(t, base);
  utimesSync(join(root, 'api/target/bom.json'), new Date(0), new Date(0));
  assert.match(findSources(root).errors.join(), /outdated.*gate\.sh java/);
});

test('NFR-017: an existing client or e2e without lockfile is an error', (t) => {
  for (const part of ['client', 'demo/e2e']) {
    assert.match(findSources(project(t, { ...base, [`${part}/package.json`]: '{}' })).errors.join(), /pnpm-lock/);
    const withLock = findSources(project(t, { ...base, [`${part}/package.json`]: '{}', [`${part}/pnpm-lock.yaml`]: '' }));
    assert.deepEqual(withLock.errors, []);
    assert.ok(withLock.sources.includes(`${part}/pnpm-lock.yaml`));
  }
});
