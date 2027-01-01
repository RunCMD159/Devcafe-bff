import { HttpClient } from '@angular/common/http';
import { inject, Injectable } from '@angular/core';
import { firstValueFrom } from 'rxjs';
import { Order, readDisplayName, readOrders } from '../domain/responses';

/**
 * The BFF answers after about 6 s at most. The browser itself sets no limit: with a hanging connection all buttons
 * would otherwise stay locked. The limit is above that, so that the response of the BFF arrives first.
 */
const LIMIT = { timeout: 10_000 };

@Injectable({ providedIn: 'root' })
export class BffRepository {
  private readonly http = inject(HttpClient);

  async displayName(): Promise<string> {
    return readDisplayName(await firstValueFrom(this.http.get<unknown>('/bff/user', LIMIT)));
  }

  async orders(): Promise<Order[]> {
    return readOrders(await firstValueFrom(this.http.get<unknown>('/api/bestellungen', LIMIT)));
  }

  /** Ends the session in the BFF. The response is unchecked: only afterwards is the logout address read. */
  async logOut(): Promise<unknown> {
    return firstValueFrom(this.http.post<unknown>('/bff/logout', null, LIMIT));
  }
}
