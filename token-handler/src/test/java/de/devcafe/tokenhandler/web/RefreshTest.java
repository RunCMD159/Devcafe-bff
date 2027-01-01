package de.devcafe.tokenhandler.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;

import de.devcafe.tokenhandler.Session;
import de.devcafe.tokenhandler.SessionStore;
import de.devcafe.tokenhandler.login.TokenRefresh;
import de.devcafe.tokenhandler.testserver.Call;
import de.devcafe.tokenhandler.testserver.Endpoint;
import de.devcafe.tokenhandler.testserver.Disruption;
import de.devcafe.tokenhandler.testserver.TestIdentityServer;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.UnaryOperator;
import javax.net.ssl.SSLContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClient;
import org.springframework.security.oauth2.core.OAuth2AccessToken;
import org.springframework.security.oauth2.core.OAuth2RefreshToken;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** Renewal of the access token over real HTTP, with the test identity server. */
@SpringBootTest(classes = TestApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import({RefreshTest.Trusted.class, RefreshTest.CatchAll.class})
@ExtendWith(OutputCaptureExtension.class)
class RefreshTest extends HttpTest {

  private static final TestIdentityServer IDP = TestIdentityServer.start();
  private static final Duration LIMIT = Duration.ofSeconds(6);

  @TestConfiguration(proxyBeanMethods = false)
  static class Trusted {
    @Bean
    SSLContext tokenHandlerSslContext() {
      return IDP.trust().sslContext();
    }
  }

  /** The error handling of the application: it must not turn the exceptions of the library into something else. */
  @RestControllerAdvice
  static class CatchAll {
    @ExceptionHandler(Exception.class)
    @ResponseStatus(HttpStatus.I_AM_A_TEAPOT)
    void everything() {}
  }

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    registry.add("token-handler.issuer", IDP::issuer);
    registry.add("token-handler.client-id", IDP::clientId);
    registry.add("token-handler.client-secret", IDP::clientSecretValue);
    registry.add("token-handler.redirect-uri", () -> "https://app.example.com/bff/callback");
  }

  @Autowired
  TokenRefresh refreshing;

  /** The real store whose saving can be made to fail in individual cases. */
  @MockitoSpyBean
  SessionStore disruptedStore;

  private ExecutorService parallel;

  @BeforeEach
  void fresh() {
    IDP.reset();
    parallel = Executors.newFixedThreadPool(12);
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

  /** A session whose access token has just expired. */
  private String expired() throws Exception {
    var id = logInUser();
    clock.ahead(Duration.ofSeconds(60));
    return id;
  }

  private HttpResponse<String> load(String id) throws IOException, InterruptedException {
    return withHeader("GET", "/api/token", id);
  }

  private List<Future<HttpResponse<String>>> concurrently(int count, String id) {
    var responses = new ArrayList<Future<HttpResponse<String>>>();
    for (var i = 0; i < count; i++) {
      var path = i % 2 == 0 ? "/api/token" : "/api/funktion";
      responses.add(parallel.submit(() -> withHeader("GET", path, id)));
    }
    return responses;
  }

  private void awaitWaiters(int count) {
    var until = System.nanoTime() + Duration.ofSeconds(4).toNanos();
    while (refreshing.waiters() < count && System.nanoTime() < until) {
      Thread.onSpinWait();
    }
    assertThat(refreshing.waiters()).isEqualTo(count);
  }

  private static HttpResponse<String> of(Future<HttpResponse<String>> response) throws Exception {
    return response.get(10, TimeUnit.SECONDS);
  }

  private Session stored(String id) {
    return store.read(id).orElseThrow();
  }

  private static boolean issued(String value) {
    return IDP.secretValues().contains(value);
  }

  private static void problem(HttpResponse<String> response, int status) {
    assertThat(response.statusCode()).isEqualTo(status);
    assertThat(response.body()).matches("\\{\"title\":\"[A-Za-z ]+\",\"status\":" + status + "}");
    assertThat(response.headers().firstValue("Content-Type").orElse("")).startsWith("application/problem+json");
    assertThat(response.headers().firstValue("Cache-Control")).hasValue("no-store");
  }

  private static void cookieDeleted(HttpResponse<String> response) {
    assertThat(response.headers().allValues("Set-Cookie")).singleElement().asString()
        .startsWith("__Host-session=;").contains("Max-Age=0", "Secure", "Path=/");
  }

  private static void sessionRemains(HttpResponse<String> response) {
    problem(response, 503);
    assertThat(response.headers().allValues("Set-Cookie")).isEmpty();
  }

  // --- Refresh (REQ-038) --------------------------------------------------------------------------------------------

  @ParameterizedTest
  @ValueSource(strings = {"/api/token", "/api/funktion"})
  @DisplayName("REQ-038: An expired access token is renewed and stored without the browser")
  void refreshed(String path) throws Exception {
    var id = expired();
    var old = stored(id);

    var response = withHeader("GET", path, id);

    assertThat(response.statusCode()).isEqualTo(200);
    assertThat(response.headers().firstValue("Location")).isEmpty();
    assertThat(IDP.refreshCalls()).isEqualTo(1);
    assertThat(issued(response.body())).isTrue();
    assertThat(response.body().equals(old.client().getAccessToken().getTokenValue())).isFalse();
    var renewed = stored(id);
    assertThat(renewed.client().getAccessToken().getTokenValue().equals(response.body())).isTrue();
    assertThat(renewed.idToken().equals(old.idToken())).isTrue();
    // The refresh moves no limit of the session.
    assertThat(renewed.createdAt()).isEqualTo(old.createdAt());
  }

  @Test
  @DisplayName("REQ-038: With more than 10 seconds of remaining lifetime no refresh happens, from 10 seconds on it does")
  void tolerance() throws Exception {
    var id = logInUser();
    clock.ahead(Duration.ofSeconds(49));
    assertThat(load(id).statusCode()).isEqualTo(200);
    assertThat(IDP.refreshCalls()).isZero();

    clock.ahead(Duration.ofSeconds(1));
    assertThat(load(id).statusCode()).isEqualTo(200);
    assertThat(IDP.refreshCalls()).isEqualTo(1);
  }

  @ParameterizedTest
  @CsvSource({"true,2", "false,1"})
  @DisplayName("REQ-038: The next refresh uses the new refresh token, without rotation still the old one")
  void rotation(boolean rotation, int secondItem) throws Exception {
    IDP.setRotation(rotation);
    var id = expired();
    assertThat(load(id).statusCode()).isEqualTo(200);
    clock.ahead(Duration.ofSeconds(60));
    assertThat(load(id).statusCode()).isEqualTo(200);

    assertThat(IDP.log()).filteredOn(a -> "refresh_token".equals(a.grantType()))
        .extracting(Call::refreshTokenNumber).containsExactly(1, secondItem);
    assertThat(IDP.log()).filteredOn(a -> "refresh_token".equals(a.grantType()))
        .extracting(Call::proof).containsOnly(Call.ClientProof.BASIC);
  }

  // --- Concurrent requests (REQ-039) ---------------------------------------------------------------------------------

  @RepeatedTest(10)
  @DisplayName("REQ-039: 10 concurrent requests of one session result in exactly one refresh and 10 times 200")
  void tenAtOnce() throws Exception {
    var id = expired();
    var stopPoint = IDP.pause(Endpoint.TOKEN);

    var responses = concurrently(10, id);
    assertThat(stopPoint.awaitRequests(1, Duration.ofSeconds(4))).isTrue();
    awaitWaiters(9);
    stopPoint.releaseIt();

    var tokens = new ArrayList<String>();
    for (var response : responses) {
      assertThat(of(response).statusCode()).isEqualTo(200);
      tokens.add(of(response).body());
    }
    assertThat(tokens.stream().distinct().count()).isEqualTo(1);
    assertThat(IDP.refreshCalls()).isEqualTo(1);
    assertThat(refreshing.waiters()).isZero();
  }

  @Test
  @DisplayName("REQ-039: The lock applies per session, another one does not wait")
  void perSession() throws Exception {
    var one = logInUser();
    var other = logInUser();
    clock.ahead(Duration.ofSeconds(60));
    var stopPoint = IDP.pause(Endpoint.TOKEN);

    var first = concurrently(1, one);
    var second = concurrently(1, other);

    assertThat(stopPoint.awaitRequests(2, Duration.ofSeconds(4))).isTrue();
    stopPoint.releaseIt();
    assertThat(of(first.get(0)).statusCode()).isEqualTo(200);
    assertThat(of(second.get(0)).statusCode()).isEqualTo(200);
  }

  @Test
  @DisplayName("REQ-039: If the session is ended during the refresh, it is not recreated and 401 follows")
  void endedMeanwhile() throws Exception {
    var id = expired();
    var stopPoint = IDP.pause(Endpoint.TOKEN);
    var response = concurrently(1, id).get(0);
    assertThat(stopPoint.awaitRequests(1, Duration.ofSeconds(4))).isTrue();

    sessions.delete(id);
    stopPoint.releaseIt();

    problem(of(response), 401);
    // No deletion of the cookie: by now it may belong to a new login.
    assertThat(of(response).headers().allValues("Set-Cookie")).isEmpty();
    assertThat(store.read(id).isEmpty()).isTrue();
  }

  // --- Rejected (REQ-040) -------------------------------------------------------------------------------------------

  @ParameterizedTest
  @ValueSource(strings = {"/api/token", "/api/funktion"})
  @DisplayName("REQ-040: A revoked refresh token ends the session: 401 and the cookie is deleted")
  void revoked(String path) throws Exception {
    var id = expired();
    IDP.discardRefreshTokens();

    var response = withHeader("GET", path, id);

    problem(response, 401);
    cookieDeleted(response);
    assertThat(store.read(id).isEmpty()).isTrue();
    assertThat(targets.arrived).hasValue(0);
    assertThat(withHeader("GET", "/bff/user", id).statusCode()).isEqualTo(401);
  }

  @Test
  @DisplayName("REQ-040: Concurrent requests share the rejection: one refresh, all 401 with deleted cookie")
  void rejectedTogether() throws Exception {
    var id = expired();
    IDP.discardRefreshTokens();
    var stopPoint = IDP.pause(Endpoint.TOKEN);

    var responses = concurrently(10, id);
    assertThat(stopPoint.awaitRequests(1, Duration.ofSeconds(4))).isTrue();
    awaitWaiters(9);
    stopPoint.releaseIt();

    for (var response : responses) {
      problem(of(response), 401);
      cookieDeleted(of(response));
    }
    assertThat(IDP.refreshCalls()).isEqualTo(1);
  }

  @Test
  @DisplayName("REQ-040: Without a refresh token the session ends when the access token expires")
  void withoutRefreshToken() throws Exception {
    var template = stored(logInUser()).client();
    var now = clock.instant();
    var client = new OAuth2AuthorizedClient(template.getClientRegistration(), template.getPrincipalName(),
        new OAuth2AccessToken(OAuth2AccessToken.TokenType.BEARER, randomness(), now.minusSeconds(60), now));
    var id = sessions.create(client, ID_TOKEN, NAME);

    var response = load(id);

    problem(response, 401);
    cookieDeleted(response);
    assertThat(IDP.refreshCalls()).isZero();
    assertThat(store.read(id).isEmpty()).isTrue();
  }

  // --- Second instance with a shared store (REQ-040) ----------------------------------------------------------------

  /** What another instance does after winning the race: it stores renewed tokens in the shared store. */
  private String renewedElsewhere(String id, Duration remaining) {
    var now = clock.instant();
    var token = randomness();
    sessions.update(id, old -> new Session(new OAuth2AuthorizedClient(old.client().getClientRegistration(),
        old.client().getPrincipalName(),
        new OAuth2AccessToken(OAuth2AccessToken.TokenType.BEARER, token, now.minusSeconds(60), now.plus(remaining)),
        new OAuth2RefreshToken(randomness(), now)), old.idToken(), old.displayName(), old.createdAt(),
        old.lastUsed()));
    return token;
  }

  @ParameterizedTest
  @ValueSource(longs = {60, 0})
  @DisplayName("REQ-040: A rejection because another instance has renewed meanwhile keeps the session")
  void renewedByAnotherInstance(long remaining, CapturedOutput log) throws Exception {
    var id = expired();
    var stopPoint = IDP.pauseRefresh();
    var responses = concurrently(3, id);
    assertThat(stopPoint.awaitRequests(1, Duration.ofSeconds(4))).isTrue();
    awaitWaiters(2);
    var before = log.getAll().length();

    var token = renewedElsewhere(id, Duration.ofSeconds(remaining));
    IDP.disrupt(Endpoint.TOKEN, Disruption.rejection("invalid_grant"));
    stopPoint.releaseIt();

    for (var response : responses) {
      // With a token that is already due again, the next request refreshes with the new refresh token.
      if (remaining > 0) {
        assertThat(of(response).statusCode()).isEqualTo(200);
        assertThat(of(response).body().equals(token)).isTrue();
      } else {
        problem(of(response), 503);
      }
      assertThat(of(response).headers().allValues("Set-Cookie")).isEmpty();
    }
    assertThat(stored(id).client().getAccessToken().getTokenValue().equals(token)).isTrue();
    var entries = log.getAll().substring(before);
    assertThat(entries.lines().filter(z -> z.contains(" INFO ") || z.contains(" WARN ") || z.contains(" ERROR ")))
        .singleElement().asString().contains("another instance");
    assertThat(entries.contains(id) || entries.contains(token)).isFalse();
  }

  // --- Disruptions (REQ-041) ----------------------------------------------------------------------------------------

  private static Disruption disruption(String kind) {
    return switch (kind) {
      case "500" -> Disruption.serverError(500);
      case "503" -> Disruption.serverError(503);
      case "500 with invalid_grant" -> Disruption.response(500, "{\"error\":\"invalid_grant\"}");
      case "invalid_client" -> Disruption.rejection("invalid_client");
      case "invalid_request" -> Disruption.rejection("invalid_request");
      case "empty response" -> Disruption.response(200, "{}");
      case "no JSON" -> Disruption.response(200, "broken");
      case "redirect" -> Disruption.forwarding(IDP.logoutAddress());
      case "abort" -> Disruption.connectionAbort();
      case "abort in the body" -> Disruption.abortAfterHeaders();
      default -> Disruption.trickle();
    };
  }

  @ParameterizedTest
  @ValueSource(strings = {"500", "503", "500 with invalid_grant", "invalid_client", "invalid_request", "empty response",
      "no JSON", "redirect", "abort", "abort in the body", "trickling"})
  @DisplayName("REQ-041: Every disruption except invalid_grant yields 503 after at most 6 seconds, the session remains")
  void disruptions(String kind, CapturedOutput log) throws Exception {
    var id = expired();
    IDP.disrupt(Endpoint.TOKEN, disruption(kind));
    var before = log.getAll().length();
    var start = System.nanoTime();

    var response = load(id);

    assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(LIMIT);
    sessionRemains(response);
    assertThat(store.read(id).isPresent()).isTrue();
    assertThat(IDP.calls(Endpoint.LOGOUT)).isZero();
    var renewed = log.getAll().substring(before);
    assertThat(renewed.lines().filter(z -> z.contains(" WARN ") || z.contains(" ERROR ")))
        .singleElement().asString().contains(" WARN ", "Refreshing the access token failed");
    assertThat(renewed.contains(id) || IDP.secretValues().stream().anyMatch(renewed::contains)).isFalse();
  }

  @Test
  @DisplayName("REQ-041: A stopped identity server yields 503; once it runs again the refresh succeeds")
  void stopped() throws Exception {
    var id = expired();
    IDP.stop();
    var start = System.nanoTime();

    sessionRemains(load(id));
    assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(LIMIT);

    IDP.restart();
    assertThat(load(id).statusCode()).isEqualTo(200);
  }

  @Test
  @DisplayName("REQ-041: If the identity server hangs, all requests of the session get 503 within 6 seconds")
  void hangs() throws Exception {
    var id = expired();
    IDP.pause(Endpoint.TOKEN);
    var start = System.nanoTime();

    for (var response : concurrently(10, id)) {
      sessionRemains(of(response));
    }

    assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(LIMIT);
    assertThat(IDP.refreshCalls()).isEqualTo(1);
    assertThat(store.read(id).isPresent()).isTrue();
  }

  @Test
  @DisplayName("REQ-041: A stopped identity server yields 503 without a session at the callback")
  void callbackStopped() throws Exception {
    var start = send("GET", "/bff/login", null);
    var cookie = start.headers().firstValue("Set-Cookie").orElseThrow().split(";")[0];
    var target = IDP.logIn(URI.create(start.headers().firstValue("Location").orElseThrow()));
    IDP.stop();

    var response = send("GET", target.getRawPath() + "?" + target.getRawQuery(), null, "Cookie", cookie);

    problem(response, 503);
    assertThat(response.headers().allValues("Set-Cookie")).noneMatch(c -> c.startsWith("__Host-session"));
  }

  // --- New login during a refresh (REQ-040) --------------------------------------------------------------------------

  @Test
  @DisplayName("REQ-040: A late rejection does not delete the cookie of a new login that has happened in the meantime")
  void lateRejection(CapturedOutput log) throws Exception {
    var old = expired();
    var stopPoint = IDP.pauseRefresh();
    var responses = concurrently(5, old);
    assertThat(stopPoint.awaitRequests(1, Duration.ofSeconds(4))).isTrue();
    awaitWaiters(4);
    var before = log.getAll().length();

    var renewed = logInUser(old);
    IDP.disrupt(Endpoint.TOKEN, Disruption.rejection("invalid_grant"));
    stopPoint.releaseIt();

    for (var response : responses) {
      problem(of(response), 401);
      assertThat(of(response).headers().allValues("Set-Cookie")).isEmpty();
    }
    assertThat(load(renewed).statusCode()).isEqualTo(200);
    var entries = log.getAll().substring(before);
    assertThat(entries.lines().filter(z -> z.contains(" WARN "))).singleElement().asString()
        .contains("session no longer existed").doesNotContain("session ended");
  }

  // --- Disrupted saving (REQ-041, REQ-053) --------------------------------------------------------------------------

  /** Makes only the saving of renewed tokens fail, as often as requested. */
  private AtomicInteger savingFails(int times) {
    var attempts = new AtomicInteger();
    doAnswer(call -> {
      String id = call.getArgument(0);
      UnaryOperator<Session> change = call.getArgument(1);
      var snapshot = disruptedStore.read(id).orElseThrow();
      var newTokens = change.apply(snapshot).client() != snapshot.client();
      if (newTokens && attempts.incrementAndGet() <= times) {
        throw new IllegalStateException("Error while " + id);
      }
      return call.callRealMethod();
    }).when(disruptedStore).update(anyString(), any());
    return attempts;
  }

  @Test
  @DisplayName("REQ-053: If saving only succeeds on the second attempt, 200 and exactly one INFO follow")
  void savingDisruptedOnce(CapturedOutput log) throws Exception {
    var id = expired();
    var attempts = savingFails(1);
    var before = log.getAll().length();

    assertThat(load(id).statusCode()).isEqualTo(200);

    assertThat(attempts).hasValue(2);
    var entries = log.getAll().substring(before);
    assertThat(entries.lines().filter(z -> z.contains(" INFO ") || z.contains(" WARN ") || z.contains(" ERROR ")))
        .singleElement().asString().contains(" INFO ", "Access token refreshed");
    assertThat(entries.contains(id)).isFalse();
    // The new refresh token is stored: the next refresh succeeds.
    clock.ahead(Duration.ofSeconds(60));
    assertThat(load(id).statusCode()).isEqualTo(200);
  }

  @Test
  @DisplayName("REQ-041: If the second attempt to save fails too, 503 and exactly one WARN follow")
  void savingPermanentlyDisrupted(CapturedOutput log) throws Exception {
    var id = expired();
    var attempts = savingFails(Integer.MAX_VALUE);
    var before = log.getAll().length();

    sessionRemains(load(id));

    assertThat(attempts).hasValue(2);
    assertThat(IDP.refreshCalls()).isEqualTo(1);
    var entries = log.getAll().substring(before);
    assertThat(entries.lines().filter(z -> z.contains(" INFO ") || z.contains(" WARN ") || z.contains(" ERROR ")))
        .singleElement().asString().contains(" WARN ", "Refreshing the access token failed");
    assertThat(entries.contains(id) || IDP.secretValues().stream().anyMatch(entries::contains)).isFalse();
  }

  // --- Token lifetime (REQ-038) -------------------------------------------------------------------------------------

  private Duration lifetime(String id) {
    var token = stored(id).client().getAccessToken();
    return Duration.between(token.getIssuedAt(), token.getExpiresAt());
  }

  private void refreshedOnlyAfter50Seconds(String id) throws Exception {
    assertThat(lifetime(id)).isEqualTo(Duration.ofSeconds(60));
    clock.ahead(Duration.ofSeconds(49));
    assertThat(load(id).statusCode()).isEqualTo(200);
    assertThat(IDP.refreshCalls()).isZero();
    clock.ahead(Duration.ofSeconds(1));
    assertThat(load(id).statusCode()).isEqualTo(200);
    assertThat(IDP.refreshCalls()).isEqualTo(1);
    assertThat(lifetime(id)).isEqualTo(Duration.ofSeconds(60));
  }

  @Test
  @DisplayName("REQ-038: Without expires_in 60 seconds apply, at login as at refresh")
  void withoutExpiresIn() throws Exception {
    IDP.setExpiresIn(null);

    refreshedOnlyAfter50Seconds(logInUser());
  }

  @ParameterizedTest
  @ValueSource(strings = {"0", "-5", "soon"})
  @DisplayName("REQ-038: An unusable expires_in counts like a missing one")
  void unusableExpiresIn(String entry) throws Exception {
    IDP.setExpiresIn(entry);

    refreshedOnlyAfter50Seconds(logInUser());
  }

  @Test
  @DisplayName("REQ-038: With a short lifetime the refresh only starts from half of it, not at every request")
  void shortLifetime() throws Exception {
    IDP.setAccessTokenLifetime(Duration.ofSeconds(8));
    var id = logInUser();
    assertThat(load(id).statusCode()).isEqualTo(200);
    clock.ahead(Duration.ofSeconds(3));
    assertThat(load(id).statusCode()).isEqualTo(200);
    assertThat(IDP.refreshCalls()).isZero();

    clock.ahead(Duration.ofSeconds(1));
    assertThat(load(id).statusCode()).isEqualTo(200);
    assertThat(load(id).statusCode()).isEqualTo(200);
    assertThat(IDP.refreshCalls()).isEqualTo(1);
  }

  // --- Response of a controller that is already writing (REQ-040, REQ-041) ------------------------------------------

  @ParameterizedTest
  @ValueSource(strings = {"/api/strom", "/api/schreiber"})
  @DisplayName("REQ-040: Even with an opened stream or writer 401 arrives and the cookie is deleted")
  void rejectedOnWrite(String path) throws Exception {
    var id = expired();
    IDP.discardRefreshTokens();

    var response = withHeader("GET", path, id);

    problem(response, 401);
    cookieDeleted(response);
  }

  @ParameterizedTest
  @ValueSource(strings = {"/api/strom", "/api/schreiber"})
  @DisplayName("REQ-041: Even with an opened stream or writer 503 arrives")
  void disruptedOnWrite(String path) throws Exception {
    var id = expired();
    IDP.disrupt(Endpoint.TOKEN, Disruption.serverError(503));
    var usual = load(id).headers().firstValue("Content-Type").orElseThrow();

    var response = withHeader("GET", path, id);

    sessionRemains(response);
    // If the application has already fetched the writer, the server no longer adds the character set in the header.
    var expected = path.equals("/api/strom") ? usual : "application/problem+json";
    assertThat(response.headers().firstValue("Content-Type")).hasValue(expected);
  }

  @Test
  @DisplayName("REQ-040: If the response has already been committed, nothing more is written and no cookie is set")
  void alreadyCommitted() throws Exception {
    var id = expired();
    IDP.discardRefreshTokens();

    var response = withHeader("GET", "/api/abgeschickt", id);

    assertThat(response.statusCode()).isEqualTo(200);
    assertThat(response.body()).isEqualTo("upfront");
    assertThat(response.headers().allValues("Set-Cookie")).isEmpty();
    assertThat(store.read(id).isEmpty()).isTrue();
  }

  // --- Log (REQ-053) ------------------------------------------------------------------------------------------------

  @Test
  @DisplayName("REQ-053: A refresh produces exactly one log entry with time, without token and session ID")
  void log(CapturedOutput log) throws Exception {
    var id = expired();
    var before = log.getAll().length();

    assertThat(load(id).statusCode()).isEqualTo(200);
    assertThat(load(id).statusCode()).isEqualTo(200);

    var renewed = log.getAll().substring(before);
    assertThat(renewed.lines().filter(z -> z.contains("Access token"))).singleElement().asString()
        .contains(" INFO ", "Access token refreshed")
        .matches("\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}.*");
    var everything = log.getAll();
    assertThat(everything.contains(id) || IDP.secretValues().stream().anyMatch(everything::contains)).isFalse();
  }
}
