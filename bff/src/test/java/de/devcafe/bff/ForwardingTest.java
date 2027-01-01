package de.devcafe.bff;

import static org.assertj.core.api.Assertions.assertThat;

import de.devcafe.tokenhandler.testserver.Disruption;
import de.devcafe.tokenhandler.testserver.Endpoint;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ForwardingTest extends BffHttpTest {

  @Test
  @DisplayName("REQ-032: GET /api/bestellungen arrives at the order API with the access token of the session")
  void forwarding() throws Exception {
    var session = signIn();

    var response = orders(session);

    assertThat(response.statusCode()).isEqualTo(200);
    assertThat(response.body()).isEqualTo(StubOrderApi.ORDERS);
    assertThat(response.headers().firstValue("Content-Type")).hasValue("application/json");
    assertThat(API.arrived).hasSize(1);
    assertThat(API.arrived.getFirst().method()).isEqualTo("GET");
    assertThat(API.arrived.getFirst().uri()).isEqualTo("/api/bestellungen");
    assertThat(bearerIsIssuedToken(0)).isTrue();
  }

  @Test
  @DisplayName("REQ-032: Only the token of the session arrives: no cookie and no foreign Authorization header")
  void withoutForeign() throws Exception {
    var session = signIn();

    var response = fetch("/api/bestellungen", "X-CSRF", "1", "Cookie", session + "; other=value",
        "Authorization", "Bearer injected", "authorization", "Basic aW5qZWN0ZWQ6aW5qZWN0ZWQ=",
        "Proxy-Authorization", "Basic aW5qZWN0ZWQ=", "X-Forwarded-Host", "evil.example.com",
        "Forwarded", "host=evil.example.com", "X-Anything", "injected");

    assertThat(response.statusCode()).isEqualTo(200);
    var headers = API.arrived.getFirst().headers();
    assertThat(headers.containsKey("Cookie")).isFalse();
    assertThat(headers.containsKey("Proxy-Authorization")).isFalse();
    assertThat(headers.containsKey("X-Forwarded-Host")).isFalse();
    assertThat(headers.containsKey("Forwarded")).isFalse();
    assertThat(headers.containsKey("X-Anything")).isFalse();
    assertThat(headers.containsKey("X-Csrf")).isFalse();
    assertThat(headers.get("Authorization")).hasSize(1);
    assertThat(bearerIsIssuedToken(0)).isTrue();
  }

  @Test
  @DisplayName("REQ-032: Cookies, CORS permission, caching and internal headers of the order API do not pass")
  void responseHeaders() throws Exception {
    var response = orders(signIn());

    assertThat(response.statusCode()).isEqualTo(200);
    assertThat(response.headers().allValues("Set-Cookie")).isEmpty();
    assertThat(response.headers().allValues("Access-Control-Allow-Origin")).isEmpty();
    assertThat(response.headers().allValues("X-Internal")).isEmpty();
    assertThat(response.headers().allValues("Cache-Control")).containsExactly("no-store");
  }

  @Test
  @DisplayName("REQ-032: An expired access token is refreshed and the new one is forwarded")
  void refreshed() throws Exception {
    var session = signIn();
    assertThat(orders(session).statusCode()).isEqualTo(200);
    clock.ahead(Duration.ofSeconds(60));

    assertThat(orders(session).statusCode()).isEqualTo(200);

    assertThat(IDP.refreshCalls()).isEqualTo(1);
    var first = API.arrived.get(0).headers().getFirst("Authorization");
    assertThat(API.arrived.get(1).headers().getFirst("Authorization").equals(first)).isFalse();
    assertThat(bearerIsIssuedToken(1)).isTrue();
  }

  @Test
  @DisplayName("REQ-036: A rejected refresh token stays 401 and a down identity server 503, neither becomes 502")
  void refreshFailures() throws Exception {
    var session = signIn();
    clock.ahead(Duration.ofSeconds(60));
    IDP.disrupt(Endpoint.TOKEN, Disruption.serverError(503));
    assertProblem(orders(session), 503);

    IDP.clearDisruption(Endpoint.TOKEN);
    IDP.discardRefreshTokens();
    assertProblem(orders(session), 401);
    assertThat(API.arrived).isEmpty();
  }

  @Test
  @DisplayName("REQ-029: No response to the browser contains a token or another secret")
  void nothingForTheBrowser() throws Exception {
    var login = begin();
    var responses = new ArrayList<HttpResponse<String>>();
    responses.add(fetch("/bff/login"));
    var callback = fetch(login.callback(), "Cookie", login.cookie());
    responses.add(callback);
    var session = pair(sets(callback, "__Host-session"));
    responses.add(fetch("/bff/user", "X-CSRF", "1", "Cookie", session));
    responses.add(orders(session));
    clock.ahead(Duration.ofSeconds(60));
    responses.add(orders(session));
    API.answerStatus(401);
    responses.add(orders(session));

    var secrets = IDP.secretValues();
    assertThat(secrets.size()).isGreaterThan(5);
    for (var response : responses) {
      var everything = response.headers().map().toString() + response.body();
      assertThat(secrets.stream().noneMatch(everything::contains)).isTrue();
    }
    assertThat(responses.get(2).statusCode()).isEqualTo(200);
  }

  /** Compared as a boolean so that no token ends up in the output of the test. */
  private static boolean bearerIsIssuedToken(int request) {
    var header = API.arrived.get(request).headers().getFirst("Authorization");
    return header != null && header.startsWith("Bearer ")
        && List.copyOf(IDP.secretValues()).contains(header.substring("Bearer ".length()));
  }
}
