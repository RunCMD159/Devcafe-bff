import { HttpClient } from '@angular/common/http';
import { inject, Injectable } from '@angular/core';
import { firstValueFrom } from 'rxjs';
import { Bestellung, leseAnzeigename, leseBestellungen } from '../domain/antworten';

@Injectable({ providedIn: 'root' })
export class BffRepository {
  private readonly http = inject(HttpClient);

  async anzeigename(): Promise<string> {
    return leseAnzeigename(await firstValueFrom(this.http.get<unknown>('/bff/user')));
  }

  async bestellungen(): Promise<Bestellung[]> {
    return leseBestellungen(await firstValueFrom(this.http.get<unknown>('/api/bestellungen')));
  }

  /** Beendet die Sitzung im BFF. Die Antwort ist ungeprüft: erst danach wird die Logout-Adresse gelesen. */
  async abmelden(): Promise<unknown> {
    return firstValueFrom(this.http.post<unknown>('/bff/logout', null));
  }
}
