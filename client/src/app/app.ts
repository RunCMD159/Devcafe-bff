import { HttpErrorResponse } from '@angular/common/http';
import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { NAVIGATION } from './core/navigation';
import { BffRepository } from './data/bff.repository';
import { Bestellung, leseLogoutAdresse } from './domain/antworten';

/** Zustand nur im Arbeitsspeicher: Der Client legt nichts im Browser ab (REQ-029). */
type Sitzung =
  | { readonly art: 'pruefen' }
  | { readonly art: 'abgemeldet' }
  | { readonly art: 'angemeldet'; readonly name: string };

const ABGELAUFEN = 'Die Sitzung ist beendet. Bitte erneut anmelden.';

function istNichtAngemeldet(fehler: unknown): boolean {
  return fehler instanceof HttpErrorResponse && fehler.status === 401;
}

@Component({
  selector: 'app-root',
  templateUrl: './app.html',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class App {
  private readonly bff = inject(BffRepository);
  private readonly navigiere = inject(NAVIGATION);

  protected readonly sitzung = signal<Sitzung>({ art: 'pruefen' });
  /** null: noch nicht geladen. */
  protected readonly bestellungen = signal<readonly Bestellung[] | null>(null);
  protected readonly meldung = signal('');
  protected readonly beschaeftigt = signal(false);

  constructor() {
    void this.pruefeAnmeldung();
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
        if (istNichtAngemeldet(fehler)) {
          this.verwerfe(ABGELAUFEN);
        } else {
          this.meldung.set('Die Bestellungen konnten nicht geladen werden. Bitte erneut versuchen.');
        }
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
        if (istNichtAngemeldet(fehler)) {
          this.verwerfe(ABGELAUFEN);
        } else {
          this.meldung.set('Das Abmelden ist fehlgeschlagen. Bitte erneut versuchen.');
        }
        return;
      }
      // Ab hier ist die Sitzung im BFF beendet: Daten verwerfen, auch wenn die Adresse nichts taugt.
      this.verwerfe('');
      try {
        this.navigiere(leseLogoutAdresse(antwort));
      } catch {
        this.meldung.set(
          'Abgemeldet. Die Abmeldung beim Identity Server war nicht möglich: Bitte den Browser schließen.',
        );
      }
    });
  }

  /** Beim Start wird nur gefragt. Ein 401 heißt „abgemeldet“ und löst keinen Login aus (REQ-044). */
  private async pruefeAnmeldung(): Promise<void> {
    try {
      this.sitzung.set({ art: 'angemeldet', name: await this.bff.anzeigename() });
    } catch (fehler) {
      this.verwerfe(
        istNichtAngemeldet(fehler) ? '' : 'Der Anmeldestatus konnte nicht geprüft werden. Bitte die Seite neu laden.',
      );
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
