import { HttpErrorResponse } from '@angular/common/http';
import {
  afterEveryRender,
  ChangeDetectionStrategy,
  Component,
  ElementRef,
  inject,
  signal,
} from '@angular/core';
import { NAVIGATION } from './core/navigation';
import { BffRepository } from './data/bff.repository';
import { Order, readLogoutUrl } from './domain/responses';
import { ErrorCause, errorCause } from './domain/errors';

/** State in memory only: the client stores nothing in the browser (REQ-029). */
type SessionState =
  | { readonly status: 'checking' }
  | { readonly status: 'unknown' }
  | { readonly status: 'logged-out' }
  | { readonly status: 'logged-in'; readonly name: string };

const EXPIRED = 'Die Sitzung ist beendet. Bitte erneut anmelden.';
/**
 * Security: without calling the logout address the session at the identity server can persist, and „Anmelden“ would let
 * the next person at the browser in without credentials.
 */
const UNCONFIRMED =
  'Abgemeldet. Die Abmeldung beim Identity Server ist nicht bestätigt: Bitte alle Fenster dieses Browsers schließen.';

/** Security: fixed texts only. Contents of an error response never reach the page. */
const PROBLEM: Record<Exclude<ErrorCause, 'logged-out'>, string> = {
  'unreachable': 'Der Dienst ist gerade nicht erreichbar.',
  'no-connection': 'Keine Verbindung zum Server.',
  other: 'Es ist ein Fehler aufgetreten.',
};

function errorCauseOf(errors: unknown): ErrorCause {
  return errorCause(errors instanceof HttpErrorResponse ? errors.status : undefined);
}

@Component({
  selector: 'app-root',
  templateUrl: './app.html',
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: { '(focusin)': 'rememberFocus($event)' },
})
export class App {
  private readonly bff = inject(BffRepository);
  private readonly navigate = inject(NAVIGATION);

  protected readonly session = signal<SessionState>({ status: 'checking' });
  /** null: not loaded yet. */
  protected readonly orders = signal<readonly Order[] | null>(null);
  protected readonly message = signal('');
  protected readonly busy = signal(false);

  private readonly root = inject<ElementRef<HTMLElement>>(ElementRef);
  private focused: Element | null = null;

  constructor() {
    // If the focused element disappears, the focus would fall to <body>: then go to the heading (NFR-018).
    afterEveryRender(() => {
      if (this.focused && !this.focused.isConnected) {
        this.focused = null;
        // Not via viewChild: that would increase the initial load by about 11 kB.
        this.root.nativeElement.querySelector('h1')?.focus();
      }
    });
    void this.checkLogin();
  }

  protected rememberFocus(event: FocusEvent): void {
    this.focused = event.target as Element;
  }

  protected async load(): Promise<void> {
    await this.run(async () => {
      this.message.set('Bestellungen werden geladen …');
      this.orders.set(null);
      try {
        const orders = await this.bff.orders();
        this.orders.set(orders);
        this.message.set(orders.length === 0 ? 'Es gibt keine Bestellungen.' : 'Bestellungen geladen.');
      } catch (errors) {
        this.report(errors, 'Die Bestellungen wurden nicht geladen. Bitte mit „Bestellungen laden“ erneut versuchen.');
      }
    });
  }

  protected async logOut(): Promise<void> {
    await this.run(async () => {
      this.message.set('Abmelden läuft …');
      let response: unknown;
      try {
        response = await this.bff.logOut();
      } catch (errors) {
        // 401: there is no session in the BFF any more (expired or first response lost), an address is missing.
        if (errorCauseOf(errors) === 'logged-out') {
          this.discard(UNCONFIRMED);
          return;
        }
        // Whether the BFF has ended the session is open: do not claim a logout.
        this.report(
          errors,
          'Das Abmelden ist fehlgeschlagen, Sie sind möglicherweise noch angemeldet. ' +
            'Bitte mit „Abmelden“ erneut versuchen.',
        );
        return;
      }
      // From here on the session in the BFF is ended: discard the data, even if the address is useless.
      this.discard('');
      try {
        this.navigate(readLogoutUrl(response));
      } catch {
        this.message.set(UNCONFIRMED);
      }
    });
  }

  /** Only repeats the question about the login status and never starts a login. */
  protected async checkAgain(): Promise<void> {
    await this.run(async () => {
      this.message.set('Anmeldestatus wird geprüft …');
      await this.checkLogin('Sie sind nicht angemeldet.');
    });
  }

  /** Only asks. A 401 means "logged out" and triggers no login (REQ-044). */
  private async checkLogin(whenLoggedOut = ''): Promise<void> {
    try {
      this.session.set({ status: 'logged-in', name: await this.bff.displayName() });
      this.message.set('');
    } catch (errors) {
      const reason = errorCauseOf(errors);
      if (reason === 'logged-out') {
        this.discard(whenLoggedOut);
      } else {
        this.session.set({ status: 'unknown' });
        this.message.set(`${PROBLEM[reason]} Der Anmeldestatus ist unbekannt.`);
      }
    }
  }

  private report(errors: unknown, consequence: string): void {
    const reason = errorCauseOf(errors);
    if (reason === 'logged-out') {
      this.discard(EXPIRED);
    } else {
      this.message.set(`${PROBLEM[reason]} ${consequence}`);
    }
  }

  private discard(message: string): void {
    this.session.set({ status: 'logged-out' });
    this.orders.set(null);
    this.message.set(message);
  }

  /** Always only one call: this way a late response cannot show data after the logout. */
  private async run(action: () => Promise<void>): Promise<void> {
    if (this.busy()) {
      return;
    }
    this.busy.set(true);
    try {
      await action();
    } finally {
      this.busy.set(false);
    }
  }
}
