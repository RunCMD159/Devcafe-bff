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
});
