import { HttpErrorResponse } from '@angular/common/http';
import { TestBed } from '@angular/core/testing';
import { appConfig } from '../app.config';
import { BffRepository } from './bff.repository';

describe('BffRepository without response', () => {
  afterEach(() => {
    vi.useRealTimers();
    vi.unstubAllGlobals();
  });

  // With the real HTTP backend: only this proves that the timeout really aborts the call.
  it.each(['displayName', 'orders', 'logOut'] as const)(
    'REQ-045: aborts „%s“ after 10 seconds and reports status 0',
    async (call) => {
      let abortSignal: AbortSignal | undefined;
      vi.stubGlobal('fetch', (_: string, init: RequestInit) => {
        abortSignal = init.signal ?? undefined;
        return new Promise((_resolve, errors) =>
          abortSignal?.addEventListener('abort', () => errors(abortSignal?.reason)),
        );
      });
      vi.useFakeTimers();
      TestBed.configureTestingModule({ providers: appConfig.providers });

      const result = TestBed.inject(BffRepository)
        [call]()
        .catch((errors: unknown) => errors);
      await vi.advanceTimersByTimeAsync(9_999);
      expect(abortSignal?.aborted).toBe(false);
      await vi.advanceTimersByTimeAsync(1);

      expect(abortSignal?.aborted).toBe(true);
      const errors = await result;
      expect(errors).toBeInstanceOf(HttpErrorResponse);
      expect((errors as HttpErrorResponse).status).toBe(0);
    },
  );
});
