package de.devcafe.tokenhandlerexample;

import static org.assertj.core.api.Assertions.assertThat;

import de.devcafe.tokenhandler.login.TokenRefresh;
import de.devcafe.tokenhandler.testserver.Call;
import de.devcafe.tokenhandler.testserver.Endpoint;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Renewal of the access token in the foreign application (REQ-038 to REQ-041). */
class RefreshChecksTest extends ExampleApplicationTest {

  /** Internal class of the library, used only to know when concurrent requests are waiting. */
  @Autowired
  TokenRefresh refreshing;

  /** A session whose access token has just expired. */
  private String expired() throws Exception {
    var session = logIn();
    clock.ahead(Duration.ofSeconds(60));
    return session;
  }

  // --- REQ-038 ------------------------------------------------------------------------------------------------------

  @Test
  @DisplayName("REQ-038: An expired access token is renewed without the browser visiting the identity server")
  void renewsWithoutBrowser() throws Exception {
    var session = expired();
    var authorizations = IDP.calls(Endpoint.AUTHORIZATION);

    var response = orders(session);

    assertThat(response.statusCode()).isEqualTo(200);
    assertThat(response.headers().firstValue("Location")).isEmpty();
    assertThat(IDP.calls(Endpoint.AUTHORIZATION)).isEqualTo(authorizations);
    assertThat(IDP.refreshCalls()).isEqualTo(1);
    assertThat(containsSecret(response.body() + response.headers().map())).isFalse();
  }

  @Test
  @DisplayName("REQ-038: With more than 10 seconds of remaining lifetime no refresh happens")
  void noEarlyRefresh() throws Exception {
    var session = logIn();
    clock.ahead(Duration.ofSeconds(49));

    assertThat(orders(session).statusCode()).isEqualTo(200);
    assertThat(IDP.refreshCalls()).isZero();
  }

  @Test
  @DisplayName("REQ-038: The next refresh uses the refresh token received with the previous one")
  void usesNewRefreshToken() throws Exception {
    var session = expired();
    assertThat(orders(session).statusCode()).isEqualTo(200);
    clock.ahead(Duration.ofSeconds(60));

    assertThat(orders(session).statusCode()).isEqualTo(200);

    assertThat(IDP.log()).filteredOn(c -> "refresh_token".equals(c.grantType()))
        .extracting(Call::refreshTokenNumber).containsExactly(1, 2);
  }

  // --- REQ-039 ------------------------------------------------------------------------------------------------------

  @Test
  @DisplayName("REQ-039: 10 concurrent requests with an expired token result in one refresh and 10 times 200")
  void oneRefreshForConcurrentRequests() throws Exception {
    var session = expired();
    var breakpoint = IDP.pauseRefresh();
    try (var parallel = Executors.newFixedThreadPool(10)) {
      var responses = new ArrayList<Future<HttpResponse<String>>>();
      for (var i = 0; i < 10; i++) {
        responses.add(parallel.submit(() -> orders(session)));
      }
      assertThat(breakpoint.awaitRequests(1, Duration.ofSeconds(4))).isTrue();
      var deadline = System.nanoTime() + Duration.ofSeconds(4).toNanos();
      while (refreshing.waiters() < 9 && System.nanoTime() < deadline) {
        Thread.onSpinWait();
      }
      assertThat(refreshing.waiters()).isEqualTo(9);
      breakpoint.releaseIt();

      for (var response : responses) {
        assertThat(response.get(10, TimeUnit.SECONDS).statusCode()).isEqualTo(200);
      }
    }
    assertThat(IDP.refreshCalls()).isEqualTo(1);
  }

  // --- REQ-040 ------------------------------------------------------------------------------------------------------

  @Test
  @DisplayName("REQ-040: A revoked refresh token ends the session: 401 and __Host-session is deleted")
  void rejectedRefreshToken() throws Exception {
    var session = expired();
    IDP.discardRefreshTokens();

    var response = orders(session);

    assertThat(response.statusCode()).isEqualTo(401);
    cookieDeleted(response, "__Host-session");
    assertThat(store.read(session).isEmpty()).isTrue();
  }

  // --- REQ-041 ------------------------------------------------------------------------------------------------------

  private void unavailableButSessionRemains(String session) throws Exception {
    var start = System.nanoTime();

    var response = orders(session);

    assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(LIMIT);
    assertThat(response.statusCode()).isEqualTo(503);
    assertThat(response.headers().allValues("Set-Cookie").isEmpty()).isTrue();
    assertThat(store.read(session).isPresent()).isTrue();
  }

  @Test
  @DisplayName("REQ-041: A stopped identity server yields 503 at the refresh, the session remains")
  void stoppedAtRefresh() throws Exception {
    var session = expired();
    IDP.stop();

    unavailableButSessionRemains(session);

    IDP.restart();
    assertThat(orders(session).statusCode()).isEqualTo(200);
  }

  @Test
  @DisplayName("REQ-041: A hanging identity server yields 503 within 6 seconds, the session remains")
  void hangingAtRefresh() throws Exception {
    var session = expired();
    IDP.pauseRefresh();

    unavailableButSessionRemains(session);
  }

  @Test
  @DisplayName("REQ-041: A stopped identity server yields 503 at the callback, no session is created")
  void stoppedAtCallback() throws Exception {
    var start = begin();
    var target = IDP.logIn(start.target());
    IDP.stop();

    var response = callback(target, Map.of("__Host-login", start.loginCookie()));

    assertThat(response.statusCode()).isEqualTo(503);
    assertThat(setCookies(response, "__Host-session").isEmpty()).isTrue();
  }
}
