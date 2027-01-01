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
import { Bestellung, leseLogoutAdresse } from './domain/antworten';
import { Ursache, ursache } from './domain/fehler';

/** Zustand nur im Arbeitsspeicher: Der Client legt nichts im Browser ab (REQ-029). */
type Sitzung =
  | { readonly art: 'pruefen' }
  | { readonly art: 'unbekannt' }
  | { readonly art: 'abgemeldet' }
  | { readonly art: 'angemeldet'; readonly name: string };

const ABGELAUFEN = 'Die Sitzung ist beendet. Bitte erneut anmelden.';
/**
 * Sicherheit: Ohne Aufruf der Logout-Adresse kann die Sitzung beim Identity Server weiterbestehen, und
 * „Anmelden“ ließe die nächste Person am Browser ohne Zugangsdaten hinein.
 */
const UNBESTAETIGT =
  'Abgemeldet. Die Abmeldung beim Identity Server ist nicht bestätigt: Bitte alle Fenster dieses Browsers schließen.';

/** Sicherheit: Nur feste Texte. Inhalte einer Fehlerantwort erreichen die Seite nie. */
const PROBLEM: Record<Exclude<Ursache, 'abgemeldet'>, string> = {
  'nicht-erreichbar': 'Der Dienst ist gerade nicht erreichbar.',
  'keine-verbindung': 'Keine Verbindung zum Server.',
  sonstiges: 'Es ist ein Fehler aufgetreten.',
};

function ursacheVon(fehler: unknown): Ursache {
  return ursache(fehler instanceof HttpErrorResponse ? fehler.status : undefined);
}

@Component({
  selector: 'app-root',
  templateUrl: './app.html',
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: { '(focusin)': 'merkeFokus($event)' },
})
export class App {
  private readonly bff = inject(BffRepository);
  private readonly navigiere = inject(NAVIGATION);

  protected readonly sitzung = signal<Sitzung>({ art: 'pruefen' });
  /** null: noch nicht geladen. */
  protected readonly bestellungen = signal<readonly Bestellung[] | null>(null);
  protected readonly meldung = signal('');
  protected readonly beschaeftigt = signal(false);

  private readonly wurzel = inject<ElementRef<HTMLElement>>(ElementRef);
  private fokussiert: Element | null = null;

  constructor() {
    // Verschwindet das fokussierte Element, fiele der Fokus auf <body>: dann zur Überschrift (NFR-018).
    afterEveryRender(() => {
      if (this.fokussiert && !this.fokussiert.isConnected) {
        this.fokussiert = null;
        // Nicht über viewChild: Das vergrößerte das erste Laden um rund 11 kB.
        this.wurzel.nativeElement.querySelector('h1')?.focus();
      }
    });
    void this.pruefeAnmeldung();
  }

  protected merkeFokus(ereignis: FocusEvent): void {
    this.fokussiert = ereignis.target as Element;
  }

  protected async laden(): Promise<void> {
    await this.ausfuehren(async () => {
      this.meldung.set('Bestellungen werden geladen …');
      this.bestellungen.set(null);
      try {
        const bestellungen = await this.bff.bestellungen();
        this.bestellungen.set(bestellungen);
        this.meldung.set(bestellungen.length === 0 ? 'Es gibt keine Bestellungen.' : 'Bestellungen geladen.');
      } catch (fehler) {
        this.melde(fehler, 'Die Bestellungen wurden nicht geladen. Bitte mit „Bestellungen laden“ erneut versuchen.');
      }
    });
  }

  protected async abmelden(): Promise<void> {
    await this.ausfuehren(async () => {
      this.meldung.set('Abmelden läuft …');
      let antwort: unknown;
      try {
        antwort = await this.bff.abmelden();
      } catch (fehler) {
        // 401: Im BFF gibt es keine Sitzung mehr (abgelaufen oder erste Antwort verloren), eine Adresse fehlt.
        if (ursacheVon(fehler) === 'abgemeldet') {
          this.verwerfe(UNBESTAETIGT);
          return;
        }
        // Ob das BFF die Sitzung beendet hat, ist offen: keine Abmeldung behaupten.
        this.melde(
          fehler,
          'Das Abmelden ist fehlgeschlagen, Sie sind möglicherweise noch angemeldet. ' +
            'Bitte mit „Abmelden“ erneut versuchen.',
        );
        return;
      }
      // Ab hier ist die Sitzung im BFF beendet: Daten verwerfen, auch wenn die Adresse nichts taugt.
      this.verwerfe('');
      try {
        this.navigiere(leseLogoutAdresse(antwort));
      } catch {
        this.meldung.set(UNBESTAETIGT);
      }
    });
  }

  /** Wiederholt nur die Frage nach dem Anmeldestatus und startet nie einen Login. */
  protected async erneutPruefen(): Promise<void> {
    await this.ausfuehren(async () => {
      this.meldung.set('Anmeldestatus wird geprüft …');
      await this.pruefeAnmeldung('Sie sind nicht angemeldet.');
    });
  }

  /** Es wird nur gefragt. Ein 401 heißt „abgemeldet“ und löst keinen Login aus (REQ-044). */
  private async pruefeAnmeldung(beiAbgemeldet = ''): Promise<void> {
    try {
      this.sitzung.set({ art: 'angemeldet', name: await this.bff.anzeigename() });
      this.meldung.set('');
    } catch (fehler) {
      const grund = ursacheVon(fehler);
      if (grund === 'abgemeldet') {
        this.verwerfe(beiAbgemeldet);
      } else {
        this.sitzung.set({ art: 'unbekannt' });
        this.meldung.set(`${PROBLEM[grund]} Der Anmeldestatus ist unbekannt.`);
      }
    }
  }

  private melde(fehler: unknown, folge: string): void {
    const grund = ursacheVon(fehler);
    if (grund === 'abgemeldet') {
      this.verwerfe(ABGELAUFEN);
    } else {
      this.meldung.set(`${PROBLEM[grund]} ${folge}`);
    }
  }

  private verwerfe(meldung: string): void {
    this.sitzung.set({ art: 'abgemeldet' });
    this.bestellungen.set(null);
    this.meldung.set(meldung);
  }

  /** Immer nur ein Aufruf: So kann eine verspätete Antwort keine Daten nach dem Abmelden anzeigen. */
  private async ausfuehren(aktion: () => Promise<void>): Promise<void> {
    if (this.beschaeftigt()) {
      return;
    }
    this.beschaeftigt.set(true);
    try {
      await aktion();
    } finally {
      this.beschaeftigt.set(false);
    }
  }
}
