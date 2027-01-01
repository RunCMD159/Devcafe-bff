import { HttpClient } from '@angular/common/http';
import { inject, Injectable } from '@angular/core';
import { firstValueFrom } from 'rxjs';
import { Bestellung, leseAnzeigename, leseBestellungen } from '../domain/antworten';

/**
 * Das BFF antwortet nach höchstens etwa 6 s. Der Browser selbst begrenzt nicht: Bei einer hängenden Verbindung
 * blieben sonst alle Knöpfe gesperrt. Die Grenze liegt darüber, damit die Antwort des BFF zuerst ankommt.
 */
const GRENZE = { timeout: 10_000 };

@Injectable({ providedIn: 'root' })
export class BffRepository {
  private readonly http = inject(HttpClient);

  async anzeigename(): Promise<string> {
    return leseAnzeigename(await firstValueFrom(this.http.get<unknown>('/bff/user', GRENZE)));
  }

  async bestellungen(): Promise<Bestellung[]> {
    return leseBestellungen(await firstValueFrom(this.http.get<unknown>('/api/bestellungen', GRENZE)));
  }

  /** Beendet die Sitzung im BFF. Die Antwort ist ungeprüft: erst danach wird die Logout-Adresse gelesen. */
  async abmelden(): Promise<unknown> {
    return firstValueFrom(this.http.post<unknown>('/bff/logout', null, GRENZE));
  }
}
