// Was geprüft wird: SBOMs, Lockfiles sowie fertige Images und Basis-Images aus demo/ (NFR-017).
import { existsSync, readdirSync, readFileSync, statSync } from 'node:fs';
import { join, posix, relative } from 'node:path';

const JAVA_ZUERST = 'zuerst `demo/gate.sh java` ausführen';

export function ermittleQuellen(wurzel) {
  const quellen = [];
  const fehler = [];
  const pom = join(wurzel, 'pom.xml');
  const module = existsSync(pom)
    ? [...readFileSync(pom, 'utf8').replace(/<!--[\s\S]*?-->/g, '').matchAll(/<module>\s*([^<\s]+)\s*<\/module>/g)].map((m) => m[1])
    : [];
  if (module.length === 0) fehler.push('pom.xml nennt keine Module, die erwarteten SBOMs sind unbekannt.');
  for (const modul of module) {
    const bom = `${modul}/target/bom.json`;
    if (!existsSync(join(wurzel, bom))) {
      fehler.push(`SBOM ${bom} fehlt – ${JAVA_ZUERST}.`);
      continue;
    }
    const stand = statSync(join(wurzel, bom)).mtimeMs;
    // Eine SBOM von vor der letzten POM-Änderung würde neue Abhängigkeiten verschweigen.
    if ([pom, join(wurzel, modul, 'pom.xml')].some((p) => existsSync(p) && statSync(p).mtimeMs > stand)) {
      fehler.push(`SBOM ${bom} ist veraltet (POM ist neuer) – ${JAVA_ZUERST}.`);
    }
    quellen.push(bom);
  }
  for (const [teil, pflicht] of [['tools/praesentation', true], ['client', false], ['demo/e2e', false]]) {
    if (!pflicht && !existsSync(join(wurzel, teil, 'package.json'))) continue;
    const lockfile = `${teil}/pnpm-lock.yaml`;
    if (existsSync(join(wurzel, lockfile))) quellen.push(lockfile);
    else fehler.push(`${lockfile} fehlt.`);
  }
  return { quellen, fehler };
}

const AUSGELASSEN = new Set(['node_modules', '.lokal', 'target', 'dist', '.angular']);
const DOCKERFILE = /^(Dockerfile|Containerfile)(\..+)?$|\.(Dockerfile|Containerfile)$/i;
const COMPOSE = /^(docker-)?compose([.-].*)?\.ya?ml$/i;
const MIT_DIGEST = /^[^\s$@]+@sha256:[0-9a-f]{64}$/;

function* dateien(ordner) {
  for (const e of readdirSync(ordner, { withFileTypes: true })) {
    const pfad = join(ordner, e.name);
    if (e.isDirectory() && !AUSGELASSEN.has(e.name)) yield* dateien(pfad);
    else if (e.isFile() && !e.name.endsWith('.dockerignore')) yield pfad;
  }
}

const ohneAnfuehrung = (text) => text.trim().replace(/^(["'])(.*)\1$/, '$2');

function ausDockerfile(text) {
  const refs = [];
  const syntax = /^#\s*syntax\s*=\s*(\S+)/im.exec(text.split(/^(?!#)/m)[0] ?? '');
  if (syntax) refs.push(syntax[1]);
  const zeilen = text.split(/\r?\n/).filter((z) => !/^\s*#/.test(z)).join('\n').replace(/\\[ \t]*\n/g, ' ').split('\n');
  const argumente = new Map();
  const stufen = new Set();
  const ersetze = (ref) => ref.replace(/\$\{(\w+)\}|\$(\w+)/g, (alles, a, b) => argumente.get(a ?? b) ?? alles);
  let vorDemErstenFrom = true;
  for (const zeile of zeilen) {
    const [anweisung = '', ...rest] = zeile.trim().split(/\s+/);
    const befehl = anweisung.toUpperCase();
    if (befehl === 'ARG' && vorDemErstenFrom) {
      const m = /^(\w+)=(.*)$/.exec(rest.join(' '));
      if (m) argumente.set(m[1], ohneAnfuehrung(m[2]));
    } else if (befehl === 'FROM') {
      vorDemErstenFrom = false;
      const [ref = '', als, name] = rest.filter((w) => !w.startsWith('--'));
      const ziel = ersetze(ref);
      if (ziel !== 'scratch' && !stufen.has(ziel.toLowerCase())) refs.push(ziel);
      if (als?.toUpperCase() === 'AS' && name) stufen.add(name.toLowerCase());
    } else if (befehl === 'COPY' || befehl === 'RUN') {
      for (const wort of rest) {
        const von = befehl === 'COPY' ? /^--from=(.+)$/.exec(wort)?.[1] : /^--mount=(?:.*,)?from=([^,]+)/.exec(wort)?.[1];
        if (von && !/^\d+$/.test(von) && !stufen.has(von.toLowerCase())) refs.push(ersetze(von));
      }
    }
  }
  return refs;
}

const einzug = (z) => z.length - z.trimStart().length;

// Zeilen desselben YAML-Blocks wie Zeile i, auf gleicher Höhe.
function geschwister(zeilen, i) {
  const tiefe = einzug(zeilen[i]);
  const gefunden = [];
  for (const schritt of [-1, 1]) {
    for (let j = i + schritt; j >= 0 && j < zeilen.length && einzug(zeilen[j]) >= tiefe; j += schritt) {
      if (einzug(zeilen[j]) === tiefe) gefunden.push(j);
    }
  }
  return gefunden;
}

// „build:“ als Kurzform (Kontext) oder mit context/dockerfile darunter. Anderes ergibt null.
function bauAngabe(zeilen, i) {
  const kurz = ohneAnfuehrung(/^\s*build\s*:(.*)$/.exec(zeilen[i])[1]);
  const felder = new Map(kurz ? [['context', kurz]] : []);
  for (let j = i + 1; !kurz && j < zeilen.length && einzug(zeilen[j]) > einzug(zeilen[i]); j++) {
    const m = /^\s*(context|dockerfile|dockerfile_inline)\s*:(.*)$/.exec(zeilen[j]);
    if (m) felder.set(m[1], ohneAnfuehrung(m[2]));
  }
  const kontext = felder.get('context') ?? '.';
  const dockerfile = felder.get('dockerfile') ?? 'Dockerfile';
  if (felder.has('dockerfile_inline') || /[$\{*&|>]/.test(kontext + dockerfile)) return null;
  return { kontext, dockerfile };
}

// Kein YAML-Parser (keine neuen Abhängigkeiten): „image:“ und „build:“ zeilenweise je Block.
function ausCompose(text) {
  const zeilen = text.split(/\r?\n/).map((z) => z.replace(/(^|\s)#.*$/, '')).filter((z) => z.trim() !== '');
  const refs = [];
  const bauten = [];
  const fehler = [];
  zeilen.forEach((zeile, i) => {
    const image = /^\s*image\s*:(.*)$/.exec(zeile);
    if (image) {
      const gebaut = geschwister(zeilen, i).some((j) => /^\s*build\s*:/.test(zeilen[j]));
      refs.push({ ref: ohneAnfuehrung(image[1]), gebaut });
    }
    for (const m of zeile.matchAll(/[{,]\s*image\s*:\s*([^,}]+)/g)) refs.push({ ref: ohneAnfuehrung(m[1]), gebaut: false });
    if (/[{,]\s*build\s*:/.test(zeile)) fehler.push(`„build:“ wird so nicht unterstützt: ${zeile.trim()}`);
    if (/^\s*build\s*:/.test(zeile)) {
      const angabe = bauAngabe(zeilen, i);
      if (!angabe) fehler.push(`„build:“ wird so nicht unterstützt: ${zeile.trim()}`);
      else bauten.push(angabe);
      // Ohne eigenen Namen wüsste der Scan nicht, welches Image läuft.
      if (!geschwister(zeilen, i).some((j) => /^\s*image\s*:/.test(zeilen[j]))) fehler.push('„build:“ ohne „image:“ im selben Dienst.');
    }
  });
  return { refs, bauten, fehler };
}

function sammle(liste, ref, datei) {
  if (!liste.has(ref)) liste.set(ref, new Set());
  liste.get(ref).add(datei);
}

// final: läuft so (mit Compose gebaut oder direkt benutzt). bauen: Dockerfiles, die kein Compose-Dienst baut;
// der Scan baut sie selbst. basis: nur Grundlage oder Build-Stufe. Alles außer selbst Gebautem braucht einen Digest.
export function ermittleImages(wurzel) {
  const demo = join(wurzel, 'demo');
  const fehler = [];
  const dockerfiles = new Set();
  const vonCompose = new Set();
  const direkt = [];
  for (const pfad of dateien(demo)) {
    const datei = relative(wurzel, pfad).split('\\').join('/');
    if (datei.startsWith('demo/scan/')) continue;
    const name = posix.basename(datei);
    if (DOCKERFILE.test(name)) dockerfiles.add(datei);
    else if (COMPOSE.test(name)) {
      const compose = ausCompose(readFileSync(pfad, 'utf8'));
      fehler.push(...compose.fehler.map((f) => `${datei}: ${f}`));
      direkt.push(...compose.refs.map((r) => ({ ...r, datei })));
      for (const { kontext, dockerfile } of compose.bauten) {
        const ziel = posix.join(posix.dirname(datei), kontext, dockerfile);
        if (existsSync(join(wurzel, ziel))) vonCompose.add(ziel);
        else fehler.push(`${datei}: Dockerfile ${ziel} fehlt.`);
      }
    }
  }
  const gebaut = new Set(direkt.filter((r) => r.gebaut).map((r) => r.ref));
  const pruefe = (ref, datei) => {
    if (gebaut.has(ref) || MIT_DIGEST.test(ref)) return true;
    fehler.push(`${datei}: Image ohne Digest: „${ref}“`);
    return false;
  };
  const final = new Map();
  for (const { ref, datei } of direkt) if (pruefe(ref, datei)) sammle(final, ref, datei);
  const basis = new Map();
  const bauen = [];
  for (const datei of new Set([...dockerfiles, ...vonCompose])) {
    const refs = [...new Set(ausDockerfile(readFileSync(join(wurzel, datei), 'utf8')))].filter((ref) => pruefe(ref, datei));
    for (const ref of refs) if (!final.has(ref) && !gebaut.has(ref)) sammle(basis, ref, datei);
    if (!vonCompose.has(datei)) bauen.push({ datei, kontext: posix.dirname(datei), benoetigt: refs });
  }
  if (final.size === 0 && bauen.length === 0) fehler.push('Unter demo/ wurde keine Image-Referenz gefunden.');
  const alsListe = (map) => [...map].map(([ref, quellen]) => ({ ref, dateien: [...quellen] }));
  return { final: alsListe(final).map((i) => ({ ...i, gebaut: gebaut.has(i.ref) })), basis: alsListe(basis), bauen, fehler };
}
