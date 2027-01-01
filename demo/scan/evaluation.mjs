// Evaluation of the scan results (NFR-012, NFR-017). Pure functions, without network and Docker.
import { stream, compareRpm } from './rpm.mjs';

const THRESHOLD = 7.0;
const HIGH = new Set(['HIGH', 'CRITICAL']);
const FIELDS = ['id', 'package', 'reason', 'expires'];

function isDate(text) {
  if (!/^\d{4}-\d{2}-\d{2}$/.test(text)) return false;
  const date = new Date(`${text}T00:00:00Z`);
  return !Number.isNaN(date.getTime()) && date.toISOString().startsWith(text);
}

// Entry in exceptions.json: { "id": "CVE-…", "package": "group:artifact", "reason": "…", "expires": "YYYY-MM-DD" }
// An exception applies up to and including the expiry date. Faulty entries do not apply and make the gate fail.
export function checkExceptions(text, today) {
  let list;
  try {
    list = JSON.parse(text);
  } catch {
    return { exceptions: [], errors: ['The exception file is not valid JSON.'] };
  }
  if (!Array.isArray(list)) return { exceptions: [], errors: ['The exception file must be a list.'] };
  const exceptions = [];
  const errors = [];
  list.forEach((e, i) => {
    const name = `Exception ${i + 1}${typeof e?.id === 'string' ? ` (${e.id})` : ''}`;
    if (typeof e !== 'object' || e === null || Array.isArray(e)) {
      errors.push(`${name}: not an object.`);
      return;
    }
    const empty = FIELDS.filter((f) => typeof e[f] !== 'string' || e[f].trim() === '');
    const unknown = Object.keys(e).filter((f) => !FIELDS.includes(f));
    if (empty.length) errors.push(`${name}: incomplete, missing ${empty.join(', ')}.`);
    else if (unknown.length) errors.push(`${name}: unknown field ${unknown.join(', ')}.`);
    else if (!isDate(e.expires)) errors.push(`${name}: expires is not a date YYYY-MM-DD.`);
    else if (e.expires < today) errors.push(`${name}: expired on ${e.expires}.`);
    else exceptions.push(e);
  });
  return { exceptions, errors };
}

const isRedHat = (ecosystem) => /^Red Hat(:|$)/.test(ecosystem ?? '');

// Entries of the vulnerability for the package. Red Hat names the stream on the entry („Red Hat:enterprise_linux:9“),
// on the installed package only „Red Hat“.
function entriesFor(vulnerability, pkg) {
  return (vulnerability.affected ?? []).filter((a) => a.package?.name === pkg.name
    && (isRedHat(pkg.ecosystem) ? isRedHat(a.package.ecosystem) : a.package.ecosystem === pkg.ecosystem));
}

// Fix versions of an entry; null stands for "without fix".
function fixesOf(entry) {
  const versions = (entry.ranges ?? []).filter((r) => r.type !== 'GIT')
    .flatMap((r) => r.events ?? []).flatMap((e) => (e.fixed ? [e.fixed] : []));
  return versions.length ? versions : [null];
}

// The scanner also assigns reports for el8, el10 and hum1 to EL9 packages. Only do not block if everything is
// unambiguous and there is no newer fix for the installed EL version.
function onlyOtherStream(pkg, vulnerabilities) {
  const installed = stream(pkg.version);
  if (!isRedHat(pkg.ecosystem) || !installed || vulnerabilities.length === 0) return false;
  return vulnerabilities.every((v) => {
    const versions = entriesFor(v, pkg).flatMap(fixesOf);
    return versions.length > 0 && versions.every((fix) => {
      if (fix === null || !stream(fix)) return false;
      const comparison = compareRpm(fix, pkg.version);
      return comparison !== null && (stream(fix) !== installed || comparison <= 0);
    });
  });
}

// One finding per origin, package, version and vulnerability.
export function findings(report, origin) {
  const found = new Map();
  for (const result of report.results ?? []) {
    const source = origin ?? result.source.path;
    for (const { package: pkg, groups = [], vulnerabilities = [] } of result.packages ?? []) {
      const merged = groups.map((g) => ({ ...g, members: [] }));
      for (const v of vulnerabilities) {
        let group = merged.find((g) => g.ids?.includes(v.id) || g.aliases?.includes(v.id));
        if (!group) merged.push(group = { ids: [v.id], members: [] });
        group.members.push(v);
      }
      for (const g of merged) {
        const severity = Number.parseFloat(g.max_severity);
        const ids = [...new Set([...(g.ids ?? []), ...(g.aliases ?? [])])];
        const finding = {
          source,
          package: pkg.name,
          version: pkg.version,
          ids,
          also: [...new Set(g.members.flatMap((v) => v.upstream ?? []))],
          score: Number.isFinite(severity) && severity > 0 ? severity : null,
          high: g.members.some((v) => HIGH.has(String(v.database_specific?.severity).toUpperCase())),
          fixed: [...new Set(g.members.flatMap((v) => entriesFor(v, pkg).flatMap(fixesOf)).filter(Boolean))],
          otherStream: onlyOtherStream(pkg, g.members),
        };
        found.set([source, pkg.name, pkg.version, ...[...ids].sort()].join(' '), finding);
      }
    }
  }
  return [...found.values()];
}

export const covers = (exception, finding) => exception.package === finding.package && finding.ids.includes(exception.id);

// A finding without a rating blocks like a high one: it must not pass silently.
export function rate(list, exceptions) {
  const result = { blocking: [], excepted: [], otherRedHat: [], low: [] };
  for (const finding of list) {
    const severe = finding.score === null || finding.score >= THRESHOLD || finding.high;
    if (!severe) result.low.push(finding);
    else if (finding.otherStream) result.otherRedHat.push(finding);
    else if (exceptions.some((a) => covers(a, finding))) result.excepted.push(finding);
    else result.blocking.push(finding);
  }
  return result;
}

const keyOf = (b) => [b.package, b.version, ...[...b.ids].sort()].join(' ');

// Only what actually runs is blocked: findings that no longer occur in the final image are information.
export function onlyInBaseImage(base, final) {
  const running = new Set(final.map(keyOf));
  return base.filter((b) => !running.has(keyOf(b)));
}

// osv-scanner: 0 = no findings, 1 = findings. Anything else is an error, even with readable output (e.g. network
// failure). expected: paths that have to occur with at least one package; null = any package is enough (image).
export function checkScannerRun({ code, stdout, expected }) {
  if (code !== 0 && code !== 1) return { errors: [`osv-scanner failed (exit code ${code}).`] };
  let json;
  try {
    json = JSON.parse(stdout);
  } catch {
    return { errors: ['osv-scanner delivered no readable JSON.'] };
  }
  const withPackages = (json.results ?? []).filter((r) => r.packages?.length > 0);
  if (withPackages.length === 0) return { json, errors: ['osv-scanner found no packages.'] };
  const errors = (expected ?? [])
    .filter((path) => !withPackages.some((r) => r.source?.path === path))
    .map((path) => `osv-scanner found no packages in ${path}.`);
  return { json, errors };
}

// Gitleaks also ends with 0 if git fails and nothing was checked. Therefore the amount counts.
export function checkGitleaks({ code, stdout, stderr, kind }) {
  const errors = [];
  if (code !== 0) {
    let leaks = [];
    try {
      leaks = JSON.parse(stdout);
    } catch { /* message follows below */ }
    // Only print rule and location, never the value.
    for (const f of Array.isArray(leaks) ? leaks : []) {
      const commit = f.Commit ? ` (commit ${f.Commit.slice(0, 7)})` : '';
      errors.push(`Secret: ${f.RuleID} in ${String(f.File).replace(/^\/scan\//, '')}:${f.StartLine}${commit}`);
    }
    if (errors.length === 0) errors.push(`Gitleaks failed (exit code ${code}).`);
  }
  if (/(^|\s)ERR\s/.test(stderr)) errors.push('Gitleaks reports errors, the scan is incomplete.');
  const pattern = kind === 'history' ? /(\d+) commits scanned/ : /scanned ~(\d+) bytes/;
  if (!(Number(pattern.exec(stderr)?.[1]) > 0)) {
    errors.push(`Gitleaks checked nothing (${kind === 'history' ? 'Git history' : 'working directory'}).`);
  }
  return { errors };
}
