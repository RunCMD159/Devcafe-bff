import { HttpClient, provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { csrfInterceptor } from './csrf.interceptor';

describe('csrfInterceptor', () => {
  let http: HttpClient;
  let server: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(withInterceptors([csrfInterceptor])), provideHttpClientTesting()],
    });
    http = TestBed.inject(HttpClient);
    server = TestBed.inject(HttpTestingController);
  });

  afterEach(() => server.verify());

  it('REQ-034: ergänzt X-CSRF bei eigenen Pfaden', () => {
    http.get('/api/bestellungen').subscribe();
    expect(server.expectOne('/api/bestellungen').request.headers.get('X-CSRF')).toBe('1');
  });

  it.each(['//fremd.example/api/x', 'https://fremd.example/bff/user'])(
    'REQ-034: ergänzt nichts bei %s',
    (url) => {
      http.get(url).subscribe();
      expect(server.expectOne(url).request.headers.has('X-CSRF')).toBe(false);
    },
  );
});
