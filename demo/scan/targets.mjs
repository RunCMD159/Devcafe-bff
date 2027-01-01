// What is checked: SBOMs, lockfiles as well as final images and base images from demo/ (NFR-017).
import { existsSync, readdirSync, readFileSync, statSync } from 'node:fs';
import { join, posix, relative } from 'node:path';

const JAVA_FIRST = 'run `demo/gate.sh java` first';

export function findSources(root) {
  const sources = [];
  const errors = [];
  const pom = join(root, 'pom.xml');
  const modules = existsSync(pom)
    ? [...readFileSync(pom, 'utf8').replace(/<!--[\s\S]*?-->/g, '').matchAll(/<module>\s*([^<\s]+)\s*<\/module>/g)].map((m) => m[1])
    : [];
  if (modules.length === 0) errors.push('pom.xml names no modules, the expected SBOMs are unknown.');
  for (const moduleName of modules) {
    const bom = `${moduleName}/target/bom.json`;
    if (!existsSync(join(root, bom))) {
      errors.push(`SBOM ${bom} is missing – ${JAVA_FIRST}.`);
      continue;
    }
    const generated = statSync(join(root, bom)).mtimeMs;
    // An SBOM from before the last POM change would conceal new dependencies.
    if ([pom, join(root, moduleName, 'pom.xml')].some((p) => existsSync(p) && statSync(p).mtimeMs > generated)) {
      errors.push(`SBOM ${bom} is outdated (POM is newer) – ${JAVA_FIRST}.`);
    }
    sources.push(bom);
  }
  for (const [part, required] of [['tools/presentation', true], ['client', false], ['demo/e2e', false]]) {
    if (!required && !existsSync(join(root, part, 'package.json'))) continue;
    const lockfile = `${part}/pnpm-lock.yaml`;
    if (existsSync(join(root, lockfile))) sources.push(lockfile);
    else errors.push(`${lockfile} is missing.`);
  }
  return { sources, errors };
}

const SKIPPED = new Set(['node_modules', '.local', 'target', 'dist', '.angular']);
const DOCKERFILE = /^(Dockerfile|Containerfile)(\..+)?$|\.(Dockerfile|Containerfile)$/i;
const COMPOSE = /^(docker-)?compose([.-].*)?\.ya?ml$/i;
const WITH_DIGEST = /^[^\s$@]+@sha256:[0-9a-f]{64}$/;

function* filesUnder(directory) {
  for (const e of readdirSync(directory, { withFileTypes: true })) {
    const path = join(directory, e.name);
    if (e.isDirectory() && !SKIPPED.has(e.name)) yield* filesUnder(path);
    else if (e.isFile() && !e.name.endsWith('.dockerignore')) yield path;
  }
}

const unquote = (text) => text.trim().replace(/^(["'])(.*)\1$/, '$2');

function fromDockerfile(text) {
  const refs = [];
  const syntax = /^#\s*syntax\s*=\s*(\S+)/im.exec(text.split(/^(?!#)/m)[0] ?? '');
  if (syntax) refs.push(syntax[1]);
  const lines = text.split(/\r?\n/).filter((z) => !/^\s*#/.test(z)).join('\n').replace(/\\[ \t]*\n/g, ' ').split('\n');
  const args = new Map();
  const stages = new Set();
  const substitute = (ref) => ref.replace(/\$\{(\w+)\}|\$(\w+)/g, (match, a, b) => args.get(a ?? b) ?? match);
  let beforeFirstFrom = true;
  for (const line of lines) {
    const [instruction = '', ...rest] = line.trim().split(/\s+/);
    const command = instruction.toUpperCase();
    if (command === 'ARG' && beforeFirstFrom) {
      const m = /^(\w+)=(.*)$/.exec(rest.join(' '));
      if (m) args.set(m[1], unquote(m[2]));
    } else if (command === 'FROM') {
      beforeFirstFrom = false;
      const [ref = '', as, name] = rest.filter((w) => !w.startsWith('--'));
      const target = substitute(ref);
      if (target !== 'scratch' && !stages.has(target.toLowerCase())) refs.push(target);
      if (as?.toUpperCase() === 'AS' && name) stages.add(name.toLowerCase());
    } else if (command === 'COPY' || command === 'RUN') {
      for (const word of rest) {
        const from = command === 'COPY' ? /^--from=(.+)$/.exec(word)?.[1] : /^--mount=(?:.*,)?from=([^,]+)/.exec(word)?.[1];
        if (from && !/^\d+$/.test(from) && !stages.has(from.toLowerCase())) refs.push(substitute(from));
      }
    }
  }
  return refs;
}

const indent = (z) => z.length - z.trimStart().length;

// Lines of the same YAML block as line i, at the same level.
function siblings(lines, i) {
  const depth = indent(lines[i]);
  const found = [];
  for (const step of [-1, 1]) {
    for (let j = i + step; j >= 0 && j < lines.length && indent(lines[j]) >= depth; j += step) {
      if (indent(lines[j]) === depth) found.push(j);
    }
  }
  return found;
}

// "build:" as short form (context) or with context/dockerfile below it. Anything else yields null.
function buildSpec(lines, i) {
  const short = unquote(/^\s*build\s*:(.*)$/.exec(lines[i])[1]);
  const fields = new Map(short ? [['context', short]] : []);
  for (let j = i + 1; !short && j < lines.length && indent(lines[j]) > indent(lines[i]); j++) {
    const m = /^\s*(context|dockerfile|dockerfile_inline)\s*:(.*)$/.exec(lines[j]);
    if (m) fields.set(m[1], unquote(m[2]));
  }
  const context = fields.get('context') ?? '.';
  const dockerfile = fields.get('dockerfile') ?? 'Dockerfile';
  if (fields.has('dockerfile_inline') || /[$\{*&|>]/.test(context + dockerfile)) return null;
  return { context, dockerfile };
}

// No YAML parser (no new dependencies): "image:" and "build:" line by line per block.
function fromCompose(text) {
  const lines = text.split(/\r?\n/).map((z) => z.replace(/(^|\s)#.*$/, '')).filter((z) => z.trim() !== '');
  const refs = [];
  const builds = [];
  const errors = [];
  lines.forEach((line, i) => {
    const image = /^\s*image\s*:(.*)$/.exec(line);
    if (image) {
      const built = siblings(lines, i).some((j) => /^\s*build\s*:/.test(lines[j]));
      refs.push({ ref: unquote(image[1]), built });
    }
    for (const m of line.matchAll(/[{,]\s*image\s*:\s*([^,}]+)/g)) refs.push({ ref: unquote(m[1]), built: false });
    if (/[{,]\s*build\s*:/.test(line)) errors.push(`"build:" is not supported in this form: ${line.trim()}`);
    if (/^\s*build\s*:/.test(line)) {
      const spec = buildSpec(lines, i);
      if (!spec) errors.push(`"build:" is not supported in this form: ${line.trim()}`);
      else builds.push(spec);
      // Without an own name the scan would not know which image runs.
      if (!siblings(lines, i).some((j) => /^\s*image\s*:/.test(lines[j]))) errors.push('"build:" without "image:" in the same service.');
    }
  });
  return { refs, builds, errors };
}

function collect(list, ref, file) {
  if (!list.has(ref)) list.set(ref, new Set());
  list.get(ref).add(file);
}

// final: runs like this (built with Compose or used directly). toBuild: Dockerfiles that no Compose service builds;
// the scan builds them itself. base: only foundation or build stage. Everything but self-built needs a digest.
export function findImages(root) {
  const demo = join(root, 'demo');
  const errors = [];
  const dockerfiles = new Set();
  const builtByCompose = new Set();
  const direct = [];
  for (const path of filesUnder(demo)) {
    const file = relative(root, path).split('\\').join('/');
    if (file.startsWith('demo/scan/')) continue;
    const name = posix.basename(file);
    if (DOCKERFILE.test(name)) dockerfiles.add(file);
    else if (COMPOSE.test(name)) {
      const compose = fromCompose(readFileSync(path, 'utf8'));
      errors.push(...compose.errors.map((f) => `${file}: ${f}`));
      direct.push(...compose.refs.map((r) => ({ ...r, file })));
      for (const { context, dockerfile } of compose.builds) {
        const target = posix.join(posix.dirname(file), context, dockerfile);
        if (existsSync(join(root, target))) builtByCompose.add(target);
        else errors.push(`${file}: Dockerfile ${target} is missing.`);
      }
    }
  }
  const built = new Set(direct.filter((r) => r.built).map((r) => r.ref));
  const accept = (ref, file) => {
    if (built.has(ref) || WITH_DIGEST.test(ref)) return true;
    errors.push(`${file}: image without digest: "${ref}"`);
    return false;
  };
  const final = new Map();
  for (const { ref, file } of direct) if (accept(ref, file)) collect(final, ref, file);
  const base = new Map();
  const toBuild = [];
  for (const file of new Set([...dockerfiles, ...builtByCompose])) {
    const refs = [...new Set(fromDockerfile(readFileSync(join(root, file), 'utf8')))].filter((ref) => accept(ref, file));
    for (const ref of refs) if (!final.has(ref) && !built.has(ref)) collect(base, ref, file);
    if (!builtByCompose.has(file)) toBuild.push({ file, context: posix.dirname(file), required: refs });
  }
  if (final.size === 0 && toBuild.length === 0) errors.push('No image reference found under demo/.');
  const asList = (map) => [...map].map(([ref, sources]) => ({ ref, files: [...sources] }));
  return { final: asList(final).map((i) => ({ ...i, built: built.has(i.ref) })), base: asList(base), toBuild, errors };
}
