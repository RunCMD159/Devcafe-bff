import { provideHttpClientTesting, HttpTestingController } from '@angular/common/http/testing';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { App } from './app';
import { appConfig } from './app.config';
import { NAVIGATION } from './core/navigation';

const ORDERS = [{ nummer: 'B-1001', artikel: 'Filterpapier', menge: 5 }];
const LOGOUT = 'https://login.example.com/logout';

describe('App', () => {
  let fixture: ComponentFixture<App>;
  let server: HttpTestingController;
  let navigate: ReturnType<typeof vi.fn<(address: string) => void>>;

  beforeEach(() => {
    navigate = vi.fn<(address: string) => void>();
    TestBed.configureTestingModule({
      providers: [...appConfig.providers, provideHttpClientTesting(), { provide: NAVIGATION, useValue: navigate }],
    });
    server = TestBed.inject(HttpTestingController);
    fixture = TestBed.createComponent(App);
    fixture.detectChanges();
  });

  afterEach(() => server.verify());

  const element = (): HTMLElement => fixture.nativeElement as HTMLElement;
  const actions = (): string[] =>
    Array.from(element().querySelectorAll('a, button'), (e) => e.textContent?.trim() ?? '');
  const message = (): string => element().querySelector('[role="status"]')?.textContent?.trim() ?? '';

  async function settle(): Promise<void> {
    // The test responses only resolve promises: wait for one round of the event loop.
    await new Promise((done) => setTimeout(done));
    await fixture.whenStable();
    fixture.detectChanges();
  }

  async function click(text: string): Promise<void> {
    const button = Array.from(element().querySelectorAll('button')).find((b) => b.textContent?.trim() === text);
    expect(button, text).toBeDefined();
    button?.click();
    fixture.detectChanges();
  }

  async function answerStart(loggedIn: boolean): Promise<void> {
    const request = server.expectOne('/bff/user');
    expect(request.request.headers.get('X-CSRF')).toBe('1');
    if (loggedIn) {
      request.flush({ anzeigename: 'Anna Beispiel' });
    } else {
      request.flush(null, { status: 401, statusText: 'Unauthorized' });
    }
    await settle();
  }

  it('REQ-044: offers only „Anmelden“ when logged out and starts no login', async () => {
    await answerStart(false);

    expect(actions()).toEqual(['Anmelden']);
    expect(element().querySelector('a')?.getAttribute('href')).toBe('/bff/login');
    expect(navigate).not.toHaveBeenCalled();
    expect(message()).toBe('');
  });

  it('REQ-044: offers no action before the status check has been answered', () => {
    expect(actions()).toEqual([]);
    server.expectOne('/bff/user');
  });

  it('REQ-044: shows display name, „Bestellungen laden“ and „Abmelden“ when logged in', async () => {
    await answerStart(true);

    expect(element().textContent).toContain('Anna Beispiel');
    expect(actions()).toEqual(['Bestellungen laden', 'Abmelden']);
  });

  it('REQ-044: shows the orders and the display name after „Bestellungen laden“', async () => {
    await answerStart(true);
    await click('Bestellungen laden');
    server.expectOne('/api/bestellungen').flush(ORDERS);
    await settle();

    const entries = element().querySelectorAll('li');
    expect(entries).toHaveLength(1);
    expect(entries[0]?.textContent).toContain('B-1001');
    expect(entries[0]?.textContent).toContain('Filterpapier');
    expect(element().textContent).toContain('Anna Beispiel');
  });

  it('REQ-044: does not load twice and does not log out while loading', async () => {
    await answerStart(true);
    await click('Bestellungen laden');
    await click('Bestellungen laden');
    await click('Abmelden');

    server.expectOne('/api/bestellungen').flush([]);
    server.expectNone('/bff/logout');
    await settle();
    expect(message()).toBe('Es gibt keine Bestellungen.');
  });

  it('REQ-044: is logged out after 401 while loading, without starting a login', async () => {
    await answerStart(true);
    await click('Bestellungen laden');
    server.expectOne('/api/bestellungen').flush(null, { status: 401, statusText: 'Unauthorized' });
    await settle();

    expect(actions()).toEqual(['Anmelden']);
    expect(message()).toContain('Sitzung ist beendet');
    expect(navigate).not.toHaveBeenCalled();
  });

  it('REQ-044: reports an error while loading and stays logged in', async () => {
    await answerStart(true);
    await click('Bestellungen laden');
    server.expectOne('/api/bestellungen').flush(null, { status: 502, statusText: 'Bad Gateway' });
    await settle();

    expect(message()).toContain('erneut versuchen');
    expect(actions()).toEqual(['Bestellungen laden', 'Abmelden']);
  });

  it('REQ-044: discards the data on logout and follows the logout address', async () => {
    await answerStart(true);
    await click('Bestellungen laden');
    server.expectOne('/api/bestellungen').flush(ORDERS);
    await settle();
    await click('Abmelden');
    const request = server.expectOne('/bff/logout');
    expect(request.request.method).toBe('POST');
    expect(request.request.headers.get('X-CSRF')).toBe('1');
    request.flush({ logoutUrl: LOGOUT });
    await settle();

    expect(navigate).toHaveBeenCalledExactlyOnceWith(LOGOUT);
    expect(element().querySelectorAll('li')).toHaveLength(0);
    expect(element().textContent).not.toContain('Anna Beispiel');
    expect(actions()).toEqual(['Anmelden']);
  });

  it('NFR-015: follows no logout address without https', async () => {
    await answerStart(true);
    await click('Abmelden');
    server.expectOne('/bff/logout').flush({ logoutUrl: 'javascript:alert(1)' });
    await settle();

    expect(navigate).not.toHaveBeenCalled();
    expect(actions()).toEqual(['Anmelden']);
    expect(message()).not.toBe('');
  });

  it('REQ-044: stays logged in if the logout fails', async () => {
    await answerStart(true);
    await click('Abmelden');
    server.expectOne('/bff/logout').flush(null, { status: 503, statusText: 'Unavailable' });
    await settle();

    expect(actions()).toEqual(['Bestellungen laden', 'Abmelden']);
    expect(message()).toContain('Abmelden ist fehlgeschlagen');
    expect(navigate).not.toHaveBeenCalled();
  });

  const DISRUPTIONS = [
    ['502', 502, 'Der Dienst ist gerade nicht erreichbar.'],
    ['503', 503, 'Der Dienst ist gerade nicht erreichbar.'],
    ['keine Verbindung', 0, 'Keine Verbindung zum Server.'],
    ['403', 403, 'Es ist ein Fehler aufgetreten.'],
    ['404', 404, 'Es ist ein Fehler aufgetreten.'],
    ['500', 500, 'Es ist ein Fehler aufgetreten.'],
  ] as const;

  function fail(url: string, status: number): void {
    const request = server.expectOne(url);
    if (status === 0) {
      request.error(new ProgressEvent('error'));
    } else {
      request.flush({ detail: 'SECRET java.lang.IllegalStateException' }, { status, statusText: 'SECRET' });
    }
  }

  const heading = (): HTMLElement | null => element().querySelector('h1');

  async function focus(text: string): Promise<HTMLElement> {
    const target = Array.from(element().querySelectorAll('button')).find((b) => b.textContent?.trim() === text);
    expect(target, text).toBeDefined();
    target!.focus();
    await click(text);
    return target!;
  }

  it.each(DISRUPTIONS)('REQ-045: explains %s at startup and only repeats the status check', async (_, status, text) => {
    fail('/bff/user', status);
    await settle();

    expect(message()).toContain(text);
    expect(element().textContent).not.toContain('SECRET');
    // Unknown state: neither claim to be logged out nor offer a login.
    expect(actions()).toEqual(['Erneut versuchen']);

    await click('Erneut versuchen');
    await click('Erneut versuchen');
    await answerStart(true);

    expect(actions()).toEqual(['Bestellungen laden', 'Abmelden']);
    expect(message()).toBe('');
    expect(navigate).not.toHaveBeenCalled();
  });

  it('REQ-045: is logged out if the repeated status check yields 401', async () => {
    fail('/bff/user', 503);
    await settle();
    await click('Erneut versuchen');
    await answerStart(false);

    expect(actions()).toEqual(['Anmelden']);
    expect(message()).toBe('Sie sind nicht angemeldet.');
    expect(navigate).not.toHaveBeenCalled();
  });

  it.each(DISRUPTIONS)('REQ-045: explains %s while loading and allows repeating the call', async (_, status, text) => {
    await answerStart(true);
    await click('Bestellungen laden');
    fail('/api/bestellungen', status);
    await settle();

    expect(message()).toContain(text);
    expect(message()).toContain('„Bestellungen laden“ erneut versuchen');
    expect(element().textContent).not.toContain('SECRET');

    await click('Bestellungen laden');
    server.expectOne('/api/bestellungen').flush(ORDERS);
    await settle();
    expect(element().querySelectorAll('li')).toHaveLength(1);
  });

  it.each(DISRUPTIONS)('REQ-045: claims no logout after %s while logging out', async (_, status, text) => {
    await answerStart(true);
    await click('Abmelden');
    fail('/bff/logout', status);
    await settle();

    expect(message()).toContain(text);
    expect(message()).toContain('möglicherweise noch angemeldet');
    expect(message()).toContain('„Abmelden“ erneut versuchen');
    expect(element().textContent).not.toContain('SECRET');
    expect(actions()).toEqual(['Bestellungen laden', 'Abmelden']);

    await click('Abmelden');
    server.expectOne('/bff/logout').flush({ logoutUrl: LOGOUT });
    await settle();
    expect(navigate).toHaveBeenCalledExactlyOnceWith(LOGOUT);
  });

  it('REQ-045: shows only the general message for invalid JSON', async () => {
    await answerStart(true);
    await click('Bestellungen laden');
    server.expectOne('/api/bestellungen').flush('<html>SECRET</html>');
    await settle();

    expect(message()).toContain('Es ist ein Fehler aufgetreten.');
    expect(element().textContent).not.toContain('SECRET');
  });

  it('REQ-045: counts as logged out after 401 on logout and removes old orders', async () => {
    await answerStart(true);
    await click('Bestellungen laden');
    server.expectOne('/api/bestellungen').flush(ORDERS);
    await settle();
    await click('Abmelden');
    fail('/bff/logout', 401);
    await settle();

    expect(actions()).toEqual(['Anmelden']);
    expect(message()).toContain('Abmeldung beim Identity Server ist nicht bestätigt');
    expect(message()).toContain('alle Fenster dieses Browsers schließen');
    expect(navigate).not.toHaveBeenCalled();
    expect(element().querySelectorAll('li')).toHaveLength(0);
    expect(element().textContent).not.toContain('Anna Beispiel');
  });

  it('REQ-045: says for an empty list that there are no orders', async () => {
    await answerStart(true);
    await click('Bestellungen laden');
    server.expectOne('/api/bestellungen').flush([]);
    await settle();

    expect(message()).toBe('Es gibt keine Bestellungen.');
  });

  it('NFR-018: has exactly one live region and no second announcement via role="alert"', async () => {
    const region = element().querySelector('[role="status"]');
    await answerStart(true);
    await click('Bestellungen laden');
    fail('/api/bestellungen', 503);
    await settle();

    expect(element().querySelectorAll('[role="status"], [role="alert"], [aria-live]')).toHaveLength(1);
    // The same region since the start: only changes to existing regions are announced reliably.
    expect(element().querySelector('[role="status"]')).toBe(region);
  });

  it('NFR-018: sets no focus on the first load', async () => {
    await answerStart(true);

    expect(document.activeElement).toBe(document.body);
  });

  it.each([
    ['Bestellungen laden', '/api/bestellungen'],
    ['Abmelden', '/bff/logout'],
  ])('NFR-018: moves the focus to the heading after the session ends at „%s“', async (button, url) => {
    await answerStart(true);
    await focus(button);
    fail(url, 401);
    await settle();

    expect(document.activeElement).toBe(heading());
    expect(heading()?.getAttribute('tabindex')).toBe('-1');
  });

  it('NFR-018: leaves the focus on the button if it stays', async () => {
    await answerStart(true);
    const button = await focus('Bestellungen laden');
    expect(button.getAttribute('aria-disabled')).toBe('true');
    fail('/api/bestellungen', 503);
    await settle();

    expect(document.activeElement).toBe(button);
  });

  it('NFR-018: keeps the focus on „Erneut versuchen“ and moves it to the heading after success', async () => {
    fail('/bff/user', 503);
    await settle();
    const button = await focus('Erneut versuchen');
    expect(button.getAttribute('aria-disabled')).toBe('true');
    fail('/bff/user', 503);
    await settle();
    expect(document.activeElement).toBe(button);

    await click('Erneut versuchen');
    await answerStart(true);
    expect(document.activeElement).toBe(heading());
  });
});
