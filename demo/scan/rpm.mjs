// RPM-Versionsvergleich (epoch:version-release) für die Red-Hat-Regel. Alles Unklare ergibt null.

const EVR = /^(?:(\d+):)?([A-Za-z0-9._+~^]+)-([A-Za-z0-9._+~^]+)$/;

function zerlege(text) {
  const m = EVR.exec(text);
  return m && { epoch: m[1] ?? '0', version: m[2], release: m[3] };
}

// Wie rpmvercmp: Ziffern- und Buchstabenblöcke einzeln, „~“ sortiert vor allem, „^“ kurz nach dem Ende.
function vergleicheTeil(a, b) {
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
    const zahl = /^\d/.test(l);
    if (zahl !== /^\d/.test(r)) return zahl ? 1 : -1;
    const [m, n] = zahl ? [l, r].map((s) => s.replace(/^0+/, '')) : [l, r];
    if (zahl && m.length !== n.length) return Math.sign(m.length - n.length);
    if (m !== n) return m < n ? -1 : 1;
  }
  return 0;
}

export function vergleicheRpm(a, b) {
  const [x, y] = [zerlege(a), zerlege(b)];
  if (!x || !y) return null;
  return vergleicheTeil(x.epoch, y.epoch) || vergleicheTeil(x.version, y.version) || vergleicheTeil(x.release, y.release);
}

// Red-Hat-Stand aus dem Release: „290.el9_9.2“ -> el9, „1.hum1“ -> hum1.
export function stand(evr) {
  const release = zerlege(evr)?.release;
  if (!release) return null;
  const el = /(?:^|[.+_])el(\d+)/.exec(release);
  if (el) return `el${el[1]}`;
  return /(?:^|\.)(hum\d+)(?![A-Za-z0-9])/.exec(release)?.[1] ?? null;
}
