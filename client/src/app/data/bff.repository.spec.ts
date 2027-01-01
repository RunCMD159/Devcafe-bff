import { HttpErrorResponse } from '@angular/common/http';
import { TestBed } from '@angular/core/testing';
import { appConfig } from '../app.config';
import { BffRepository } from './bff.repository';

describe('BffRepository ohne Antwort', () => {
  afterEach(() => {
    vi.useRealTimers();
    vi.unstubAllGlobals();
  });

  // Mit dem echten HTTP-Backend: Nur so ist belegt, dass das Zeitlimit den Aufruf wirklich abbricht.
  it.each(['anzeigename', 'bestellungen', 'abmelden'] as const)(
    'REQ-045: bricht „%s“ nach 10 Sekunden ab und meldet Status 0',
    async (aufruf) => {
      let abbruch: AbortSignal | undefined;
      vi.stubGlobal('fetch', (_: string, init: RequestInit) => {
        abbruch = init.signal ?? undefined;
        return new Promise((_fertig, fehler) =>
          abbruch?.addEventListener('abort', () => fehler(abbruch?.reason)),
        );
      });
      vi.useFakeTimers();
      TestBed.configureTestingModule({ providers: appConfig.providers });

      const ergebnis = TestBed.inject(BffRepository)
        [aufruf]()
        .catch((fehler: unknown) => fehler);
      await vi.advanceTimersByTimeAsync(9_999);
      expect(abbruch?.aborted).toBe(false);
      await vi.advanceTimersByTimeAsync(1);

      expect(abbruch?.aborted).toBe(true);
      const fehler = await ergebnis;
      expect(fehler).toBeInstanceOf(HttpErrorResponse);
      expect((fehler as HttpErrorResponse).status).toBe(0);
    },
  );
});
