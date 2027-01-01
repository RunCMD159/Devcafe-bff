// RPM version comparison (epoch:version-release) for the Red Hat rule. Everything unclear yields null.

const EVR = /^(?:(\d+):)?([A-Za-z0-9._+~^]+)-([A-Za-z0-9._+~^]+)$/;

function parse(text) {
  const m = EVR.exec(text);
  return m && { epoch: m[1] ?? '0', version: m[2], release: m[3] };
}

// Like rpmvercmp: digit and letter blocks one by one, "~" sorts before everything, "^" shortly after the end.
function compareSegment(a, b) {
  const [x, y] = [a, b].map((s) => s.match(/~|\^|\d+|[A-Za-z]+/g) ?? []);
  for (let i = 0; i < x.length || i < y.length; i++) {
    const [l, r] = [x[i], y[i]];
    if (l === r) continue;
    if (l === '~') return -1;
    if (r === '~') return 1;
    if (l === undefined) return -1;
    if (r === undefined) return 1;
    if (l === '^') return -1;
    if (r === '^') return 1;
    const numeric = /^\d/.test(l);
    if (numeric !== /^\d/.test(r)) return numeric ? 1 : -1;
    const [m, n] = numeric ? [l, r].map((s) => s.replace(/^0+/, '')) : [l, r];
    if (numeric && m.length !== n.length) return Math.sign(m.length - n.length);
    if (m !== n) return m < n ? -1 : 1;
  }
  return 0;
}

export function compareRpm(a, b) {
  const [x, y] = [parse(a), parse(b)];
  if (!x || !y) return null;
  return compareSegment(x.epoch, y.epoch) || compareSegment(x.version, y.version) || compareSegment(x.release, y.release);
}

// Red Hat stream from the release: "290.el9_9.2" -> el9, "1.hum1" -> hum1.
export function stream(evr) {
  const release = parse(evr)?.release;
  if (!release) return null;
  const el = /(?:^|[.+_])el(\d+)/.exec(release);
  if (el) return `el${el[1]}`;
  return /(?:^|\.)(hum\d+)(?![A-Za-z0-9])/.exec(release)?.[1] ?? null;
}
