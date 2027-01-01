package de.devcafe.tokenhandler.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;

import de.devcafe.tokenhandler.Session;
import de.devcafe.tokenhandler.SessionStore;
import de.devcafe.tokenhandler.login.TokenRefresh;
import de.devcafe.tokenhandler.testserver.Call;
import de.devcafe.tokenhandler.testserver.Disruption;
import de.devcafe.tokenhandler.testserver.Endpoint;
import de.devcafe.tokenhandler.testserver.TestIdentityServer;
import java.io.IOException;
import java.net.URI;
import java.net.URLDecoder;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;
import java.util.Base64;
import java.util.Map;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;
import javax.net.ssl.SSLContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import tools.jackson.databind.json.JsonMapper;

/** Logout with revocation over real HTTP, with the test identity server. */
@SpringBootTest(classes = TestApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(LogoutTest.Trusted.class)
@ExtendWith(OutputCaptureExtension.class)
class LogoutTest extends HttpTest {

  private static final TestIdentityServer IDP = TestIdentityServer.start();
  private static final Duration LIMIT = Duration.ofSeconds(6);
  private static final String START_PAGE = "https://app.example.com/";

  @TestConfiguration(proxyBeanMethods = false)
  static class Trusted {
    @Bean
    SSLContext tokenHandlerSslContext() {
      return IDP.trust().sslContext();
    }
  }

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    registry.add("token-handler.issuer", IDP::issuer);
    registry.add("token-handler.client-id", IDP::clientId);
    registry.add("token-handler.client-secret", IDP::clientSecretValue);
    registry.add("token-handler.redirect-uri", () -> "https://app.example.com/bff/callback");
  }

  @MockitoSpyBean
  SessionStore disruptedStore;

  @Autowired
  TokenRefresh refreshing;

  private ExecutorService parallel;

  @BeforeEach
  void fresh() {
    IDP.reset();
    parallel = Executors.newFixedThreadPool(6);
  }

  @AfterEach
  void end() {
    IDP.reset();
    parallel.shutdownNow();
  }

  private String logInUser() throws Exception {
    return logInUser(null);
  }

  /** @param previous session that the browser still sends along at the callback, or {@code null} */
  private String logInUser(String previous) throws Exception {
    var start = send("GET", "/bff/login", null);
    var cookie = start.headers().firstValue("Set-Cookie").orElseThrow().split(";")[0];
    var target = IDP.logIn(URI.create(start.headers().firstValue("Location").orElseThrow()));
    var response = send("GET", target.getRawPath() + "?" + target.getRawQuery(), null, "Cookie",
        previous == null ? cookie : cookie + "; __Host-session=" + previous);
    return response.headers().allValues("Set-Cookie").stream().filter(c -> c.startsWith("__Host-session="))
        .findFirst().orElseThrow().split("[=;]")[1];
  }

  private HttpResponse<String> logout(String id) throws IOException, InterruptedException {
    return withHeader("POST", "/bff/logout", id);
  }

  private static URI logoutUrl(HttpResponse<String> response) {
    var body = JsonMapper.shared().readValue(response.body(), Map.class);
    assertThat(body.keySet()).containsExactly("logoutUrl");
    return URI.create((String) body.get("logoutUrl"));
  }

  private static void loggedOut(HttpResponse<String> response) {
    assertThat(response.statusCode()).isEqualTo(200);
    assertThat(response.headers().firstValue("Cache-Control")).hasValue("no-store");
    assertThat(response.headers().allValues("Set-Cookie")).singleElement().asString()
        .startsWith("__Host-session=;").contains("Max-Age=0", "Secure", "Path=/", "HttpOnly", "SameSite=Strict");
  }

  private static boolean containsSecret(String text) {
    return IDP.secretValues().stream().anyMatch(text::contains);
  }

  /** Presents the refresh token to the identity server like a thief who copied it. */
  private static int refreshStatus(String refreshToken) throws Exception {
    var basic = Base64.getEncoder()
        .encodeToString((IDP.clientId() + ":" + IDP.clientSecretValue()).getBytes(StandardCharsets.UTF_8));
    var request = HttpRequest.newBuilder(IDP.tokenAddress())
        .header("Authorization", "Basic " + basic)
        .header("Content-Type", "application/x-www-form-urlencoded")
        .POST(HttpRequest.BodyPublishers.ofString("grant_type=refresh_token&refresh_token=" + refreshToken))
        .build();
    try (var client = IDP.trust().newClient()) {
      return client.send(request, HttpResponse.BodyHandlers.discarding()).statusCode();
    }
  }

  private String refreshToken(String id) {
    return store.read(id).orElseThrow().client().getRefreshToken().getTokenValue();
  }

  // --- Logout (REQ-042) ---------------------------------------------------------------------------------------------

  @Test
  @DisplayName("REQ-042: Logout deletes the cookie and the session; the old cookie value gets 401")
  void sessionEnded(CapturedOutput log) throws Exception {
    var id = logInUser();
    var before = log.getAll().length();

    loggedOut(logout(id));

    assertThat(store.read(id).isEmpty()).isTrue();
    assertThat(withHeader("GET", "/bff/user", id).statusCode()).isEqualTo(401);
    assertThat(withHeader("GET", "/api/token", id).statusCode()).isEqualTo(401);
    assertThat(logout(id).statusCode()).isEqualTo(401);
    var entries = log.getAll().substring(before);
    assertThat(entries.lines().filter(z -> z.contains(" INFO ") || z.contains(" WARN ") || z.contains(" ERROR ")))
        .singleElement().asString().contains(" INFO ", "Logged out");
    assertThat(entries.contains(id) || containsSecret(entries)).isFalse();
  }

  @Test
  @DisplayName("REQ-042: The refresh token is revoked with client authentication and rejected afterwards")
  void revoked() throws Exception {
    var id = logInUser();
    var token = refreshToken(id);

    loggedOut(logout(id));

    assertThat(IDP.log()).filteredOn(c -> c.endpoint() == Endpoint.REVOCATION)
        .extracting(Call::proof, Call::refreshTokenNumber, Call::status)
        .containsExactly(org.assertj.core.groups.Tuple.tuple(Call.ClientProof.BASIC, 1, 200));
    assertThat(refreshStatus(token)).isEqualTo(400);
  }

  @Test
  @DisplayName("REQ-042: The logout address carries the ID token as hint and the fixed return address")
  void address() throws Exception {
    var id = logInUser();
    var idToken = store.read(id).orElseThrow().idToken();

    var address = logoutUrl(logout(id));

    assertThat(address.toString().startsWith(IDP.logoutAddress() + "?")).isTrue();
    var parameter = Arrays.stream(address.getRawQuery().split("&")).map(p -> p.split("=", 2))
        .collect(Collectors.toMap(p -> p[0], p -> URLDecoder.decode(p[1], StandardCharsets.UTF_8)));
    assertThat(parameter.keySet()).containsExactlyInAnyOrder("id_token_hint", "post_logout_redirect_uri");
    assertThat(parameter.get("id_token_hint").equals(idToken)).isTrue();
    assertThat(parameter.get("post_logout_redirect_uri")).isEqualTo(START_PAGE);
    // The browser opens the address, the server does not call it.
    assertThat(IDP.calls(Endpoint.LOGOUT)).isZero();
  }

  @Test
  @DisplayName("REQ-042: If the store cannot delete, 503 follows and the cookie stays for another attempt")
  void storeFails(CapturedOutput log) throws Exception {
    var id = logInUser();
    doThrow(new IllegalStateException("Error while " + id)).when(disruptedStore).delete(id);
    var before = log.getAll().length();

    var response = logout(id);

    assertThat(response.statusCode()).isEqualTo(503);
    assertThat(response.headers().allValues("Set-Cookie")).isEmpty();
    assertThat(IDP.revocationCalls()).isZero();
    assertThat(log.getAll().substring(before).contains(id)).isFalse();
  }

  // --- Race: logout during a refresh (REQ-042) ----------------------------------------------------------------------

  @ParameterizedTest
  @ValueSource(booleans = {true, false})
  @DisplayName("REQ-042: Logout during a refresh wins; a refresh token received afterwards is revoked")
  void duringRefresh(boolean firstRevocationFails, CapturedOutput log) throws Exception {
    var id = logInUser();
    clock.ahead(Duration.ofSeconds(60));
    var stopPoint = IDP.pauseRefresh();
    var load = parallel.submit(() -> withHeader("GET", "/api/token", id));
    assertThat(stopPoint.awaitRequests(1, Duration.ofSeconds(4))).isTrue();
    // If the first revocation takes effect, the identity server rejects the refresh. If it fails, the server issues a
    // new refresh token, which only the library can revoke.
    if (firstRevocationFails) {
      IDP.disrupt(Endpoint.REVOCATION, Disruption.serverError(500));
    }

    loggedOut(logout(id));
    IDP.clearDisruption(Endpoint.REVOCATION);
    stopPoint.releaseIt();

    var response = load.get(10, TimeUnit.SECONDS);
    assertThat(response.statusCode()).isEqualTo(401);
    assertThat(response.headers().allValues("Set-Cookie")).isEmpty();
    assertThat(store.read(id).isEmpty()).isTrue();
    assertThat(IDP.validRefreshTokens()).isZero();
    assertThat(IDP.log()).filteredOn(c -> c.endpoint() == Endpoint.REVOCATION)
        .extracting(Call::refreshTokenNumber)
        .containsExactlyElementsOf(firstRevocationFails ? java.util.List.of(1, 2) : java.util.List.of(1));
    assertThat(containsSecret(log.getAll()) || log.getAll().contains(id)).isFalse();
  }

  @Test
  @DisplayName("REQ-042: Waiting requests get 401 without waiting for the revocation of the orphaned token")
  void waitersDoNotWaitForRevocation() throws Exception {
    var id = logInUser();
    clock.ahead(Duration.ofSeconds(60));
    var refresh = IDP.pauseRefresh();
    var responses = new ExecutorCompletionService<HttpResponse<String>>(parallel);
    for (var i = 0; i < 3; i++) {
      responses.submit(() -> withHeader("GET", "/api/token", id));
    }
    assertThat(refresh.awaitRequests(1, Duration.ofSeconds(4))).isTrue();
    awaitWaiters(2);
    IDP.disrupt(Endpoint.REVOCATION, Disruption.serverError(500));
    loggedOut(logout(id));
    IDP.clearDisruption(Endpoint.REVOCATION);
    var revocation = IDP.pause(Endpoint.REVOCATION);

    refresh.releaseIt();

    assertThat(revocation.awaitRequests(1, Duration.ofSeconds(4))).isTrue();
    for (var i = 0; i < 2; i++) {
      var waiter = responses.poll(3, TimeUnit.SECONDS);
      assertThat(waiter).isNotNull();
      assertThat(waiter.get().statusCode()).isEqualTo(401);
    }
    revocation.releaseIt();
    var owner = responses.poll(10, TimeUnit.SECONDS);
    assertThat(owner).isNotNull();
    assertThat(owner.get().statusCode()).isEqualTo(401);
    assertThat(IDP.validRefreshTokens()).isZero();
  }

  private void awaitWaiters(int count) {
    var until = System.nanoTime() + Duration.ofSeconds(4).toNanos();
    while (refreshing.waiters() < count && System.nanoTime() < until) {
      Thread.onSpinWait();
    }
    assertThat(refreshing.waiters()).isEqualTo(count);
  }

  // --- Race: new login during a refresh (REQ-042) -------------------------------------------------------------------

  @ParameterizedTest
  @ValueSource(booleans = {true, false})
  @DisplayName("REQ-042: A login during a refresh keeps the new login alive; only another login session is revoked")
  void loginDuringRefresh(boolean sameProviderSession) throws Exception {
    IDP.setSingleSignOn(sameProviderSession);
    var old = logInUser();
    clock.ahead(Duration.ofSeconds(60));
    var stopPoint = IDP.pauseRefresh();
    var load = parallel.submit(() -> withHeader("GET", "/api/token", old));
    assertThat(stopPoint.awaitRequests(1, Duration.ofSeconds(4))).isTrue();
    // Keeps the old login session valid at the server, so that the refresh still yields a new token.
    IDP.disrupt(Endpoint.REVOCATION, Disruption.serverError(500));
    var renewed = logInUser(old);
    IDP.clearDisruption(Endpoint.REVOCATION);
    var revocationsAtLogin = IDP.revocationCalls();

    stopPoint.releaseIt();

    assertThat(load.get(10, TimeUnit.SECONDS).statusCode()).isEqualTo(401);
    assertThat(revocationsAtLogin).isEqualTo(sameProviderSession ? 0 : 1);
    assertThat(IDP.revocationCalls()).isEqualTo(sameProviderSession ? 0 : 2);
    clock.ahead(Duration.ofSeconds(60));
    assertThat(withHeader("GET", "/api/token", renewed).statusCode()).isEqualTo(200);
  }

  // --- Orphaned tokens (REQ-042) ------------------------------------------------------------------------------------

  private void savingFails() {
    doAnswer(call -> {
      String id = call.getArgument(0);
      UnaryOperator<Session> change = call.getArgument(1);
      var snapshot = disruptedStore.read(id).orElseThrow();
      if (change.apply(snapshot).client() != snapshot.client()) {
        throw new IllegalStateException("Intentional");
      }
      return call.callRealMethod();
    }).when(disruptedStore).update(anyString(), any());
  }

  @ParameterizedTest
  @ValueSource(booleans = {true, false})
  @DisplayName("REQ-042: A renewed refresh token that cannot be saved is revoked, but never the one still stored")
  void notSaved(boolean rotation) throws Exception {
    IDP.setRotation(rotation);
    var id = logInUser();
    clock.ahead(Duration.ofSeconds(60));
    savingFails();

    assertThat(withHeader("GET", "/api/token", id).statusCode()).isEqualTo(503);

    assertThat(IDP.revocationCalls()).isEqualTo(rotation ? 1 : 0);
    assertThat(IDP.validRefreshTokens()).isEqualTo(rotation ? 0 : 1);
  }

  @Test
  @DisplayName("REQ-042: A new login revokes the refresh token of the session it replaces")
  void replaced() throws Exception {
    var old = logInUser();
    var token = refreshToken(old);

    var renewed = logInUser(old);

    assertThat(refreshStatus(token)).isEqualTo(400);
    assertThat(refreshStatus(refreshToken(renewed))).isEqualTo(200);
  }

  // --- Disturbed identity server (REQ-043) --------------------------------------------------------------------------

  private void endedWithWarning(String id, CapturedOutput log) throws Exception {
    var before = log.getAll().length();
    var start = System.nanoTime();

    var response = logout(id);

    assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(LIMIT);
    loggedOut(response);
    assertThat(store.read(id).isEmpty()).isTrue();
    assertThat(logoutUrl(response).getScheme()).isEqualTo("https");
    var entries = log.getAll().substring(before);
    assertThat(entries.lines().filter(z -> z.contains(" WARN ") || z.contains(" ERROR ")))
        .singleElement().asString().contains(" WARN ", "Revoking the refresh token failed");
    assertThat(entries.contains(id) || containsSecret(entries)).isFalse();
  }

  @Test
  @DisplayName("REQ-043: With a stopped identity server the session still ends, with a warning without token values")
  void stopped(CapturedOutput log) throws Exception {
    var id = logInUser();
    IDP.stop();

    endedWithWarning(id, log);
  }

  @ParameterizedTest
  @ValueSource(strings = {"hanging", "trickling", "500", "invalid_client", "redirect", "abort"})
  @DisplayName("REQ-043: Every failed revocation ends the session within 6 seconds and logs one warning")
  void failed(String kind, CapturedOutput log) throws Exception {
    var id = logInUser();
    switch (kind) {
      case "hanging" -> IDP.pause(Endpoint.REVOCATION);
      case "trickling" -> IDP.disrupt(Endpoint.REVOCATION, Disruption.trickle());
      case "500" -> IDP.disrupt(Endpoint.REVOCATION, Disruption.serverError(500));
      case "invalid_client" -> IDP.disrupt(Endpoint.REVOCATION, Disruption.rejection("invalid_client"));
      case "redirect" -> IDP.disrupt(Endpoint.REVOCATION, Disruption.forwarding(IDP.logoutAddress()));
      default -> IDP.disrupt(Endpoint.REVOCATION, Disruption.connectionAbort());
    }

    endedWithWarning(id, log);

    // No redirect is followed: token and client secret stay with the configured address.
    assertThat(IDP.calls(Endpoint.LOGOUT)).isZero();
  }

  @Test
  @DisplayName("REQ-043: Without revocation and end session endpoint the session ends and the start page is returned")
  void withoutEndpoints(CapturedOutput log) throws Exception {
    // This registration carries no provider metadata.
    var id = logIn();
    var before = log.getAll().length();

    var response = logout(id);

    loggedOut(response);
    assertThat(logoutUrl(response)).hasToString(START_PAGE);
    assertThat(log.getAll().substring(before)).contains("Revoking the refresh token failed");
  }
}
