import { provideHttpClientTesting, HttpTestingController } from '@angular/common/http/testing';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { App } from './app';
import { appConfig } from './app.config';
import { NAVIGATION } from './core/navigation';

const BESTELLUNGEN = [{ nummer: 'B-1001', artikel: 'Filterpapier', menge: 5 }];
const LOGOUT = 'https://login.example.com/logout';

describe('App', () => {
  let fixture: ComponentFixture<App>;
  let server: HttpTestingController;
  let navigiere: ReturnType<typeof vi.fn<(adresse: string) => void>>;

  beforeEach(() => {
    navigiere = vi.fn<(adresse: string) => void>();
    TestBed.configureTestingModule({
      providers: [...appConfig.providers, provideHttpClientTesting(), { provide: NAVIGATION, useValue: navigiere }],
    });
    server = TestBed.inject(HttpTestingController);
    fixture = TestBed.createComponent(App);
    fixture.detectChanges();
  });

  afterEach(() => server.verify());

  const element = (): HTMLElement => fixture.nativeElement as HTMLElement;
  const aktionen = (): string[] =>
    Array.from(element().querySelectorAll('a, button'), (e) => e.textContent?.trim() ?? '');
  const meldung = (): string => element().querySelector('[role="status"]')?.textContent?.trim() ?? '';

  async function warte(): Promise<void> {
    // Die Testantworten lösen erst Promises aus: eine Runde der Ereignisschleife abwarten.
    await new Promise((fertig) => setTimeout(fertig));
    await fixture.whenStable();
    fixture.detectChanges();
  }

  async function klicke(text: string): Promise<void> {
    const knopf = Array.from(element().querySelectorAll('button')).find((b) => b.textContent?.trim() === text);
    expect(knopf, text).toBeDefined();
    knopf?.click();
    fixture.detectChanges();
  }

  async function beantworteStart(angemeldet: boolean): Promise<void> {
    const anfrage = server.expectOne('/bff/user');
    expect(anfrage.request.headers.get('X-CSRF')).toBe('1');
    if (angemeldet) {
      anfrage.flush({ anzeigename: 'Anna Beispiel' });
    } else {
      anfrage.flush(null, { status: 401, statusText: 'Unauthorized' });
    }
    await warte();
  }

  it('REQ-044: bietet abgemeldet nur „Anmelden“ an und startet keinen Login', async () => {
    await beantworteStart(false);

    expect(aktionen()).toEqual(['Anmelden']);
    expect(element().querySelector('a')?.getAttribute('href')).toBe('/bff/login');
    expect(navigiere).not.toHaveBeenCalled();
    expect(meldung()).toBe('');
  });

  it('REQ-044: bietet vor der Antwort auf die Statusprüfung keine Aktion an', () => {
    expect(aktionen()).toEqual([]);
    server.expectOne('/bff/user');
  });

  it('REQ-044: zeigt angemeldet Anzeigename, „Bestellungen laden“ und „Abmelden“', async () => {
    await beantworteStart(true);

    expect(element().textContent).toContain('Anna Beispiel');
    expect(aktionen()).toEqual(['Bestellungen laden', 'Abmelden']);
  });

  it('REQ-044: zeigt nach „Bestellungen laden“ die Bestellungen und den Anzeigenamen', async () => {
    await beantworteStart(true);
    await klicke('Bestellungen laden');
    server.expectOne('/api/bestellungen').flush(BESTELLUNGEN);
    await warte();

    const eintraege = element().querySelectorAll('li');
    expect(eintraege).toHaveLength(1);
    expect(eintraege[0]?.textContent).toContain('B-1001');
    expect(eintraege[0]?.textContent).toContain('Filterpapier');
    expect(element().textContent).toContain('Anna Beispiel');
  });

  it('REQ-044: lädt nicht doppelt und meldet sich nicht während des Ladens ab', async () => {
    await beantworteStart(true);
    await klicke('Bestellungen laden');
    await klicke('Bestellungen laden');
    await klicke('Abmelden');

    server.expectOne('/api/bestellungen').flush([]);
    server.expectNone('/bff/logout');
    await warte();
    expect(meldung()).toBe('Es gibt keine Bestellungen.');
  });

  it('REQ-044: ist nach 401 beim Laden abgemeldet, ohne Login zu starten', async () => {
    await beantworteStart(true);
    await klicke('Bestellungen laden');
    server.expectOne('/api/bestellungen').flush(null, { status: 401, statusText: 'Unauthorized' });
    await warte();

    expect(aktionen()).toEqual(['Anmelden']);
    expect(meldung()).toContain('Sitzung ist beendet');
    expect(navigiere).not.toHaveBeenCalled();
  });

  it('REQ-044: meldet einen Fehler beim Laden und bleibt angemeldet', async () => {
    await beantworteStart(true);
    await klicke('Bestellungen laden');
    server.expectOne('/api/bestellungen').flush(null, { status: 502, statusText: 'Bad Gateway' });
    await warte();

    expect(meldung()).toContain('erneut versuchen');
    expect(aktionen()).toEqual(['Bestellungen laden', 'Abmelden']);
  });

  it('REQ-044: verwirft beim Abmelden die Daten und folgt der Logout-Adresse', async () => {
    await beantworteStart(true);
    await klicke('Bestellungen laden');
    server.expectOne('/api/bestellungen').flush(BESTELLUNGEN);
    await warte();
    await klicke('Abmelden');
    const anfrage = server.expectOne('/bff/logout');
    expect(anfrage.request.method).toBe('POST');
    expect(anfrage.request.headers.get('X-CSRF')).toBe('1');
    anfrage.flush({ logoutUrl: LOGOUT });
    await warte();

    expect(navigiere).toHaveBeenCalledExactlyOnceWith(LOGOUT);
    expect(element().querySelectorAll('li')).toHaveLength(0);
    expect(element().textContent).not.toContain('Anna Beispiel');
    expect(aktionen()).toEqual(['Anmelden']);
  });

  it('NFR-015: folgt keiner Logout-Adresse ohne https', async () => {
    await beantworteStart(true);
    await klicke('Abmelden');
    server.expectOne('/bff/logout').flush({ logoutUrl: 'javascript:alert(1)' });
    await warte();

    expect(navigiere).not.toHaveBeenCalled();
    expect(aktionen()).toEqual(['Anmelden']);
    expect(meldung()).not.toBe('');
  });

  it('REQ-044: bleibt angemeldet, wenn das Abmelden fehlschlägt', async () => {
    await beantworteStart(true);
    await klicke('Abmelden');
    server.expectOne('/bff/logout').flush(null, { status: 503, statusText: 'Unavailable' });
    await warte();

    expect(aktionen()).toEqual(['Bestellungen laden', 'Abmelden']);
    expect(meldung()).toContain('Abmelden ist fehlgeschlagen');
    expect(navigiere).not.toHaveBeenCalled();
  });

  const STOERUNGEN = [
    ['502', 502, 'Der Dienst ist gerade nicht erreichbar.'],
    ['503', 503, 'Der Dienst ist gerade nicht erreichbar.'],
    ['keine Verbindung', 0, 'Keine Verbindung zum Server.'],
    ['403', 403, 'Es ist ein Fehler aufgetreten.'],
    ['404', 404, 'Es ist ein Fehler aufgetreten.'],
    ['500', 500, 'Es ist ein Fehler aufgetreten.'],
  ] as const;

  function scheitere(url: string, status: number): void {
    const anfrage = server.expectOne(url);
    if (status === 0) {
      anfrage.error(new ProgressEvent('error'));
    } else {
      anfrage.flush({ detail: 'GEHEIM java.lang.IllegalStateException' }, { status, statusText: 'GEHEIM' });
    }
  }

  const ueberschrift = (): HTMLElement | null => element().querySelector('h1');

  async function fokussiere(text: string): Promise<HTMLElement> {
    const ziel = Array.from(element().querySelectorAll('button')).find((b) => b.textContent?.trim() === text);
    expect(ziel, text).toBeDefined();
    ziel!.focus();
    await klicke(text);
    return ziel!;
  }

  it.each(STOERUNGEN)('REQ-045: erklärt beim Start %s und wiederholt nur die Statusprüfung', async (_, status, text) => {
    scheitere('/bff/user', status);
    await warte();

    expect(meldung()).toContain(text);
    expect(element().textContent).not.toContain('GEHEIM');
    // Unbekannter Stand: weder „abgemeldet“ behaupten noch einen Login anbieten.
    expect(aktionen()).toEqual(['Erneut versuchen']);

    await klicke('Erneut versuchen');
    await klicke('Erneut versuchen');
    await beantworteStart(true);

    expect(aktionen()).toEqual(['Bestellungen laden', 'Abmelden']);
    expect(meldung()).toBe('');
    expect(navigiere).not.toHaveBeenCalled();
  });

  it('REQ-045: ist abgemeldet, wenn die wiederholte Statusprüfung 401 ergibt', async () => {
    scheitere('/bff/user', 503);
    await warte();
    await klicke('Erneut versuchen');
    await beantworteStart(false);

    expect(aktionen()).toEqual(['Anmelden']);
    expect(meldung()).toBe('Sie sind nicht angemeldet.');
    expect(navigiere).not.toHaveBeenCalled();
  });

  it.each(STOERUNGEN)('REQ-045: erklärt beim Laden %s und lässt den Aufruf wiederholen', async (_, status, text) => {
    await beantworteStart(true);
    await klicke('Bestellungen laden');
    scheitere('/api/bestellungen', status);
    await warte();

    expect(meldung()).toContain(text);
    expect(meldung()).toContain('„Bestellungen laden“ erneut versuchen');
    expect(element().textContent).not.toContain('GEHEIM');

    await klicke('Bestellungen laden');
    server.expectOne('/api/bestellungen').flush(BESTELLUNGEN);
    await warte();
    expect(element().querySelectorAll('li')).toHaveLength(1);
  });

  it.each(STOERUNGEN)('REQ-045: behauptet nach %s beim Abmelden keine Abmeldung', async (_, status, text) => {
    await beantworteStart(true);
    await klicke('Abmelden');
    scheitere('/bff/logout', status);
    await warte();

    expect(meldung()).toContain(text);
    expect(meldung()).toContain('möglicherweise noch angemeldet');
    expect(meldung()).toContain('„Abmelden“ erneut versuchen');
    expect(element().textContent).not.toContain('GEHEIM');
    expect(aktionen()).toEqual(['Bestellungen laden', 'Abmelden']);

    await klicke('Abmelden');
    server.expectOne('/bff/logout').flush({ logoutUrl: LOGOUT });
    await warte();
    expect(navigiere).toHaveBeenCalledExactlyOnceWith(LOGOUT);
  });

  it('REQ-045: zeigt bei ungültigem JSON nur die allgemeine Meldung', async () => {
    await beantworteStart(true);
    await klicke('Bestellungen laden');
    server.expectOne('/api/bestellungen').flush('<html>GEHEIM</html>');
    await warte();

    expect(meldung()).toContain('Es ist ein Fehler aufgetreten.');
    expect(element().textContent).not.toContain('GEHEIM');
  });

  it('REQ-045: gilt nach 401 beim Abmelden als abgemeldet und entfernt alte Bestellungen', async () => {
    await beantworteStart(true);
    await klicke('Bestellungen laden');
    server.expectOne('/api/bestellungen').flush(BESTELLUNGEN);
    await warte();
    await klicke('Abmelden');
    scheitere('/bff/logout', 401);
    await warte();

    expect(aktionen()).toEqual(['Anmelden']);
    expect(meldung()).toContain('Abmeldung beim Identity Server ist nicht bestätigt');
    expect(meldung()).toContain('alle Fenster dieses Browsers schließen');
    expect(navigiere).not.toHaveBeenCalled();
    expect(element().querySelectorAll('li')).toHaveLength(0);
    expect(element().textContent).not.toContain('Anna Beispiel');
  });

  it('REQ-045: sagt bei leerer Liste, dass es keine Bestellungen gibt', async () => {
    await beantworteStart(true);
    await klicke('Bestellungen laden');
    server.expectOne('/api/bestellungen').flush([]);
    await warte();

    expect(meldung()).toBe('Es gibt keine Bestellungen.');
  });

  it('NFR-018: hat genau eine Live-Region und keine zweite Ankündigung über role="alert"', async () => {
    const region = element().querySelector('[role="status"]');
    await beantworteStart(true);
    await klicke('Bestellungen laden');
    scheitere('/api/bestellungen', 503);
    await warte();

    expect(element().querySelectorAll('[role="status"], [role="alert"], [aria-live]')).toHaveLength(1);
    // Dieselbe Region seit dem Start: Nur Änderungen an vorhandenen Regionen werden zuverlässig angekündigt.
    expect(element().querySelector('[role="status"]')).toBe(region);
  });

  it('NFR-018: setzt beim ersten Laden keinen Fokus', async () => {
    await beantworteStart(true);

    expect(document.activeElement).toBe(document.body);
  });

  it.each([
    ['Bestellungen laden', '/api/bestellungen'],
    ['Abmelden', '/bff/logout'],
  ])('NFR-018: führt den Fokus nach Sitzungsende bei „%s“ zur Überschrift', async (knopf, url) => {
    await beantworteStart(true);
    await fokussiere(knopf);
    scheitere(url, 401);
    await warte();

    expect(document.activeElement).toBe(ueberschrift());
    expect(ueberschrift()?.getAttribute('tabindex')).toBe('-1');
  });

  it('NFR-018: lässt den Fokus auf dem Knopf, wenn er bleibt', async () => {
    await beantworteStart(true);
    const knopf = await fokussiere('Bestellungen laden');
    expect(knopf.getAttribute('aria-disabled')).toBe('true');
    scheitere('/api/bestellungen', 503);
    await warte();

    expect(document.activeElement).toBe(knopf);
  });

  it('NFR-018: behält den Fokus auf „Erneut versuchen“ und führt ihn nach Erfolg zur Überschrift', async () => {
    scheitere('/bff/user', 503);
    await warte();
    const knopf = await fokussiere('Erneut versuchen');
    expect(knopf.getAttribute('aria-disabled')).toBe('true');
    scheitere('/bff/user', 503);
    await warte();
    expect(document.activeElement).toBe(knopf);

    await klicke('Erneut versuchen');
    await beantworteStart(true);
    expect(document.activeElement).toBe(ueberschrift());
  });
});
