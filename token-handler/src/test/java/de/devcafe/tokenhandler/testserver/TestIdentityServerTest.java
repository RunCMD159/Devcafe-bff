package de.devcafe.tokenhandler.testserver;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nimbusds.jose.crypto.RSASSAVerifier;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.util.JSONObjectUtils;
import com.nimbusds.jwt.SignedJWT;
import java.io.IOException;
import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;
import javax.net.ssl.SSLHandshakeException;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.ssl.SslBundle;
import org.springframework.boot.ssl.jks.JksSslStoreBundle;
import org.springframework.boot.ssl.jks.JksSslStoreDetails;
import org.springframework.security.oauth2.client.registration.ClientRegistrations;

/**
 * Checks the test tool itself. The assertions never compare whole responses with tokens, so that no values end up in
 * the test output on failure.
 */
class TestIdentityServerTest {

  private static final String REDIRECT_URI = "https://app.example.com/bff/callback";
  /** Short enough for hanging tests to be fast, long enough for the first TLS setup on a loaded machine. */
  private static final Duration SHORT = Duration.ofMillis(500);
  private static final Duration PATIENCE = Duration.ofSeconds(10);

  private static final AdjustableClock CLOCK = new AdjustableClock();
  private static TestIdentityServer server;
  private static HttpClient client;

  @BeforeAll
  static void start() {
    server = TestIdentityServer.start(CLOCK);
    client = server.trust().newClient();
  }

  @AfterAll
  static void end() {
    client.close();
    server.close();
  }

  @BeforeEach
  void reset() {
    server.reset();
    CLOCK.rewind();
  }

  @Test
  @DisplayName("REQ-027: Login with PKCE delivers a signed ID token with nonce and an access token for order-api")
  void loginWithPkce() throws Exception {
    var authentication = new LoginSetup();
    var redirectBack = server.logIn(authentication.address());
    var parameter = parameter(redirectBack);
    assertThat(redirectBack.getHost() + redirectBack.getPath()).isEqualTo("app.example.com/bff/callback");
    assertThat(authentication.state.equals(parameter.get("state"))).isTrue();

    var response = redeem(parameter.get("code"), authentication.verifier);

    assertThat(response.status).isEqualTo(200);
    var key = (RSAKey) JWKSet.parse(fetch(server.jwksAddress()).body()).getKeys().getFirst();
    assertThat(key.isPrivate()).isFalse();
    var id = SignedJWT.parse(response.text("id_token"));
    var access = SignedJWT.parse(response.text("access_token"));
    assertThat(id.verify(new RSASSAVerifier(key))).isTrue();
    assertThat(access.verify(new RSASSAVerifier(key))).isTrue();
    assertThat(id.getHeader().getAlgorithm().getName()).isEqualTo("RS256");
    var claims = id.getJWTClaimsSet();
    assertThat(claims.getIssuer()).isEqualTo(server.issuer());
    assertThat(claims.getAudience()).containsExactly(server.clientId());
    assertThat(claims.getSubject()).isEqualTo("anna");
    assertThat(claims.getStringClaim("name")).isEqualTo("Anna Beispiel");
    assertThat(claims.getStringClaim("nonce")).isEqualTo(authentication.nonce);
    assertThat(access.getJWTClaimsSet().getAudience()).containsExactly("order-api");
    assertThat(server.codeRedemptions()).isEqualTo(1);
    assertThat(server.log()).filteredOn(a -> a.endpoint() == Endpoint.TOKEN).singleElement().satisfies(call -> {
      assertThat(call.proof()).isEqualTo(Call.ClientProof.BASIC);
      assertThat(call.status()).isEqualTo(200);
    });
  }

  @Test
  @DisplayName("REQ-027: Client authentication in the form is accepted as well")
  void clientProofInForm() throws Exception {
    var authentication = new LoginSetup();
    var form = codeForm(code(authentication), authentication.verifier);
    form.put("client_id", server.clientId());
    form.put("client_secret", server.clientSecretValue());

    assertThat(send(server.tokenAddress(), form, null, PATIENCE).status).isEqualTo(200);
    assertThat(server.log()).last().extracting(Call::proof).isEqualTo(Call.ClientProof.FORM);
  }

  @Test
  @DisplayName("REQ-027: a wrong PKCE verifier is rejected and uses up the code")
  void wrongVerifier() throws Exception {
    var authentication = new LoginSetup();
    var code = code(authentication);

    var response = redeem(code, randomness());

    assertThat(response.status).isEqualTo(400);
    assertThat(response.text("error")).isEqualTo("invalid_grant");
    assertThat(redeem(code, authentication.verifier).status).isEqualTo(400);
  }

  @Test
  @DisplayName("REQ-027: a wrong client secret is rejected with 401")
  void wrongClientSecret() throws Exception {
    var authentication = new LoginSetup();
    var code = code(authentication);

    var response = send(server.tokenAddress(), codeForm(code, authentication.verifier), basic(randomness()), PATIENCE);

    assertThat(response.status).isEqualTo(401);
    assertThat(response.text("error")).isEqualTo("invalid_client");
    var without = send(server.tokenAddress(), codeForm(code, authentication.verifier), null, PATIENCE);
    assertThat(without.status).isEqualTo(401);
  }

  @Test
  @DisplayName("REQ-027: a wrong redirect address, missing PKCE and a missing nonce are rejected at authorization")
  void wrongAuthorizationRequest() throws Exception {
    var foreign = new LoginSetup().with("redirect_uri", REDIRECT_URI + "/anders");
    var response = fetch(foreign.address());
    assertThat(response.statusCode()).isEqualTo(400);
    assertThat(response.headers().firstValue("Location")).isEmpty();

    var withoutPkce = new LoginSetup().with("code_challenge_method", "plain");
    var rejected = parameter(server.logIn(withoutPkce.address()));
    assertThat(rejected.get("error")).isEqualTo("invalid_request");
    assertThat(withoutPkce.state.equals(rejected.get("state"))).isTrue();
    assertThat(rejected.containsKey("code")).isFalse();
    var withoutNonce = parameter(server.logIn(new LoginSetup().with("nonce", "").address()));
    assertThat(withoutNonce.get("error")).isEqualTo("invalid_request");
    var withoutOpenid = parameter(server.logIn(new LoginSetup().with("scope", "profile").address()));
    assertThat(withoutOpenid.get("error")).isEqualTo("invalid_scope");

    var redeemedWrongly = new LoginSetup();
    var form = codeForm(code(redeemedWrongly), redeemedWrongly.verifier);
    form.put("redirect_uri", REDIRECT_URI + "/anders");
    assertThat(send(server.tokenAddress(), form, basic(), PATIENCE).status).isEqualTo(400);
  }

  @Test
  @DisplayName("REQ-027: a used code is rejected and ends the login that originated from it")
  void usedCode() throws Exception {
    var authentication = new LoginSetup();
    var code = code(authentication);
    var first = redeem(code, authentication.verifier);

    var second = redeem(code, authentication.verifier);

    assertThat(second.status).isEqualTo(400);
    assertThat(refresh(first.text("refresh_token")).status).isEqualTo(400);
  }

  @Test
  @DisplayName("REQ-027: an expired code is rejected")
  void expiredCode() throws Exception {
    var authentication = new LoginSetup();
    var code = code(authentication);
    CLOCK.advance(Duration.ofMinutes(2));

    assertThat(redeem(code, authentication.verifier).status).isEqualTo(400);
  }

  @Test
  @DisplayName("REQ-027: the error response of the identity server at authorization is configurable")
  void errorResponseOnAuthorization() {
    server.disrupt(Endpoint.AUTHORIZATION, Disruption.rejection("access_denied"));
    var authentication = new LoginSetup();

    var response = parameter(server.logIn(authentication.address()));

    assertThat(response.get("error")).isEqualTo("access_denied");
    assertThat(authentication.state.equals(response.get("state"))).isTrue();
    assertThat(response.containsKey("code")).isFalse();
  }

  @Test
  @DisplayName("REQ-038: rotation delivers a new refresh token, the old one is no longer valid and ends the login")
  void rotation() throws Exception {
    var firstItem = loggedIn().text("refresh_token");

    var response = refresh(firstItem);
    assertThat(response.status).isEqualTo(200);
    var secondItem = response.text("refresh_token");
    assertThat(secondItem.equals(firstItem)).isFalse();
    assertThat(SignedJWT.parse(response.text("id_token")).getJWTClaimsSet().getClaim("nonce")).isNull();

    assertThat(refresh(firstItem).text("error")).isEqualTo("invalid_grant");
    assertThat(refresh(secondItem).text("error")).isEqualTo("invalid_grant");
    assertThat(server.refreshCalls()).isEqualTo(3);
    assertThat(server.validRefreshTokens()).isZero();
    assertThat(server.log()).filteredOn(a -> "refresh_token".equals(a.grantType()))
        .extracting(Call::refreshTokenNumber).containsExactly(1, 1, 2);
  }

  @Test
  @DisplayName("REQ-038: without rotation the refresh token stays valid and no new one is returned")
  void withoutRotation() throws Exception {
    server.setRotation(false);
    var token = loggedIn().text("refresh_token");

    var first = refresh(token);
    var second = refresh(token);

    assertThat(first.status).isEqualTo(200);
    assertThat(first.values.containsKey("refresh_token")).isFalse();
    assertThat(second.status).isEqualTo(200);
  }

  @Test
  @DisplayName("REQ-038: the lifetime of the access token is configurable and follows the set clock")
  void lifetime() throws Exception {
    server.setAccessTokenLifetime(Duration.ofSeconds(15));

    var response = loggedIn();

    assertThat(((Number) response.values.get("expires_in")).intValue()).isEqualTo(15);
    var claims = SignedJWT.parse(response.text("access_token")).getJWTClaimsSet();
    assertThat(claims.getExpirationTime().toInstant()).isEqualTo(CLOCK.instant().plusSeconds(15));
  }

  @Test
  @DisplayName("REQ-039: parallel refresh calls are counted while the server pauses them")
  void countsParallelCalls() throws Exception {
    server.setRotation(false);
    var token = loggedIn().text("refresh_token");
    var stopPoint = server.pause(Endpoint.TOKEN);
    var running = new ArrayList<java.util.concurrent.CompletableFuture<HttpResponse<String>>>();
    for (var i = 0; i < 10; i++) {
      running.add(client.sendAsync(request(server.tokenAddress(), refreshForm(token), basic(), PATIENCE),
          BodyHandlers.ofString()));
    }

    assertThat(stopPoint.awaitRequests(10, PATIENCE)).isTrue();
    assertThat(server.refreshCalls()).isEqualTo(10);
    assertThat(running).noneMatch(f -> f.isDone());
    stopPoint.releaseIt();

    for (var f : running) {
      assertThat(f.get(10, TimeUnit.SECONDS).statusCode()).isEqualTo(200);
    }
  }

  @Test
  @DisplayName("REQ-040: a configured rejection delivers invalid_grant, afterwards it works again")
  void rejection() throws Exception {
    var token = loggedIn().text("refresh_token");
    server.disrupt(Endpoint.TOKEN, Disruption.rejection("invalid_grant"));

    var rejected = refresh(token);
    assertThat(rejected.status).isEqualTo(400);
    assertThat(rejected.text("error")).isEqualTo("invalid_grant");

    server.clearDisruption(Endpoint.TOKEN);
    assertThat(refresh(token).status).isEqualTo(200);
  }

  @Test
  @DisplayName("REQ-040: discarded and expired refresh tokens are rejected")
  void discardedAndExpired() throws Exception {
    var discarded = loggedIn().text("refresh_token");
    server.discardRefreshTokens();
    assertThat(refresh(discarded).text("error")).isEqualTo("invalid_grant");

    var old = loggedIn().text("refresh_token");
    CLOCK.advance(Duration.ofHours(11));
    assertThat(refresh(old).text("error")).isEqualTo("invalid_grant");
  }

  @Test
  @DisplayName("REQ-041: a hanging token endpoint leads to a timeout at the client, other endpoints keep answering")
  void hang() throws Exception {
    var token = loggedIn().text("refresh_token");
    var stopPoint = server.pause(Endpoint.TOKEN);

    assertThatThrownBy(() -> send(server.tokenAddress(), refreshForm(token), basic(), SHORT))
        .isInstanceOf(HttpTimeoutException.class);

    assertThat(stopPoint.awaitRequests(1, PATIENCE)).isTrue();
    assertThat(server.refreshCalls()).isEqualTo(1);
    assertThat(fetch(server.jwksAddress()).statusCode()).isEqualTo(200);
  }

  @Test
  @DisplayName("REQ-041: server errors and connection aborts are configurable")
  void serverErrorAndAbort() throws Exception {
    var token = loggedIn().text("refresh_token");
    server.disrupt(Endpoint.TOKEN, Disruption.serverError(503));
    assertThat(refresh(token).status).isEqualTo(503);

    server.disrupt(Endpoint.TOKEN, Disruption.connectionAbort());
    assertThatThrownBy(() -> refresh(token)).isInstanceOf(IOException.class)
        .isNotInstanceOf(HttpTimeoutException.class);

    server.clearDisruption(Endpoint.TOKEN);
    assertThat(refresh(token).status).isEqualTo(200);
  }

  @Test
  @DisplayName("REQ-041: the server can be stopped and restarted on the same port")
  void stopAndRestart() throws Exception {
    var token = loggedIn().text("refresh_token");
    var before = server.issuer();

    server.stop();
    try (var fresh = server.trust().newClient()) {
      assertThatThrownBy(() -> fresh.send(HttpRequest.newBuilder(server.jwksAddress()).timeout(PATIENCE).build(),
          BodyHandlers.ofString())).isInstanceOf(IOException.class);
    }
    server.restart();

    assertThat(server.issuer()).isEqualTo(before);
    assertThat(refresh(token).status).isEqualTo(200);
  }

  @Test
  @DisplayName("REQ-042: a revoked refresh token is rejected")
  void revocation() throws Exception {
    var token = loggedIn().text("refresh_token");

    var response = send(server.revocationAddress(), new LinkedHashMap<>(Map.of("token", token)), basic(), PATIENCE);

    assertThat(response.status).isEqualTo(200);
    assertThat(server.revocationCalls()).isEqualTo(1);
    assertThat(server.validRefreshTokens()).isZero();
    assertThat(refresh(token).text("error")).isEqualTo("invalid_grant");
    var unknown = send(server.revocationAddress(), new LinkedHashMap<>(Map.of("token", randomness())), basic(), PATIENCE);
    assertThat(unknown.status).isEqualTo(200);
  }

  @Test
  @DisplayName("REQ-042: revocation without valid client authentication is rejected and has no effect")
  void revocationWithoutProof() throws Exception {
    var token = loggedIn().text("refresh_token");

    var response = send(server.revocationAddress(), new LinkedHashMap<>(Map.of("token", token)), basic(randomness()), PATIENCE);

    assertThat(response.status).isEqualTo(401);
    assertThat(refresh(token).status).isEqualTo(200);
  }

  @Test
  @DisplayName("REQ-043: a disrupted revocation is counted and leaves the token valid")
  void revocationDisrupted() throws Exception {
    var token = loggedIn().text("refresh_token");
    server.disrupt(Endpoint.REVOCATION, Disruption.serverError(500));
    var form = new LinkedHashMap<>(Map.of("token", token));

    assertThat(send(server.revocationAddress(), form, basic(), PATIENCE).status).isEqualTo(500);
    server.pause(Endpoint.REVOCATION);
    assertThatThrownBy(() -> send(server.revocationAddress(), form, basic(), SHORT))
        .isInstanceOf(HttpTimeoutException.class);

    assertThat(server.revocationCalls()).isEqualTo(2);
    assertThat(server.validRefreshTokens()).isEqualTo(1);
  }

  @Test
  @DisplayName("REQ-027: the discovery matches the issuer and is read by Spring Security")
  void discovery() throws Exception {
    try (var standard = server.trust().trustByDefault()) {
      var registration = ClientRegistrations.fromIssuerLocation(server.issuer())
          .clientId(server.clientId()).clientSecret(server.clientSecretValue()).build();

      var provider = registration.getProviderDetails();
      assertThat(provider.getIssuerUri()).isEqualTo(server.issuer());
      assertThat(provider.getAuthorizationUri()).isEqualTo(server.authorizationAddress().toString());
      assertThat(provider.getTokenUri()).isEqualTo(server.tokenAddress().toString());
      assertThat(provider.getJwkSetUri()).isEqualTo(server.jwksAddress().toString());
      assertThat(provider.getConfigurationMetadata())
          .containsEntry("revocation_endpoint", server.revocationAddress().toString())
          .containsEntry("end_session_endpoint", server.logoutAddress().toString());
    }
  }

  @Test
  @DisplayName("REQ-041: without the truststore the TLS setup fails")
  void withoutTruststore() {
    try (var foreign = HttpClient.newHttpClient()) {
      var request = HttpRequest.newBuilder(server.jwksAddress()).timeout(PATIENCE).build();

      assertThatThrownBy(() -> foreign.send(request, BodyHandlers.ofString()))
          .isInstanceOf(SSLHandshakeException.class);
    }
    assertThat(server.calls(Endpoint.KEY)).isZero();
  }

  @Test
  @DisplayName("REQ-041: a Spring SSL bundle with the truststore trusts exactly this server without changing the JVM")
  void sslBundle() throws Exception {
    var trust = server.trust();
    var properties = trust.springProperties("idp");
    var prefix = "spring.ssl.bundle.jks.idp.truststore.";
    var bundle = SslBundle.of(new JksSslStoreBundle(null, new JksSslStoreDetails(properties.get(prefix + "type"),
        null, properties.get(prefix + "location"), properties.get(prefix + "password"))));

    try (var withBundle = HttpClient.newBuilder().sslContext(bundle.createSslContext()).build()) {
      var response = withBundle.send(HttpRequest.newBuilder(server.jwksAddress()).timeout(PATIENCE).build(),
          BodyHandlers.ofString());
      assertThat(response.statusCode()).isEqualTo(200);
    }
    assertThat(trust.certificatePem()).startsWith("-----BEGIN CERTIFICATE-----");
  }

  @Test
  @DisplayName("REQ-039: resetting deletes counters, disruptions, tokens and settings")
  void resets() throws Exception {
    var token = loggedIn().text("refresh_token");
    server.disrupt(Endpoint.TOKEN, Disruption.serverError(500));
    server.setUser("ben", "Ben Muster");
    refresh(token);

    server.reset();

    assertThat(server.refreshCalls()).isZero();
    assertThat(server.log()).isEmpty();
    assertThat(server.secretValues()).hasSize(1);
    assertThat(refresh(token).status).isEqualTo(400);
    var id = SignedJWT.parse(loggedIn().text("id_token")).getJWTClaimsSet();
    assertThat(id.getSubject()).isEqualTo("anna");
  }

  @Test
  @DisplayName("REQ-039: resetting waits for running requests so that no leftovers end up in the next test")
  void resetAwaitsRunningRequests() throws Exception {
    var beforeEntry = new CountDownLatch(1);
    var resume = new CountDownLatch(1);
    var stopPoint = server.pause(Endpoint.TOKEN);
    server.beforeLogging = () -> {
      beforeEntry.countDown();
      try {
        resume.await(10, TimeUnit.SECONDS);
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
      }
    };
    var halted = client.sendAsync(request(server.tokenAddress(), refreshForm(randomness()), basic(), PATIENCE),
        BodyHandlers.ofString());
    assertThat(stopPoint.awaitRequests(1, PATIENCE)).isTrue();

    var resetter = new Thread(server::reset);
    resetter.start();
    assertThat(beforeEntry.await(10, TimeUnit.SECONDS)).isTrue();
    // Continue only once the reset is waiting (or, if it does not wait, has already finished).
    while (resetter.getState() != Thread.State.WAITING && resetter.getState() != Thread.State.TERMINATED) {
      Thread.onSpinWait();
    }
    resume.countDown();
    resetter.join(PATIENCE);
    halted.handle((response, error) -> response).get(10, TimeUnit.SECONDS);
    server.beforeLogging = () -> {};

    assertThat(server.log()).isEmpty();
    assertThat(server.refreshCalls()).isZero();
  }

  @Test
  @DisplayName("REQ-041: close also ends hanging requests and leaves no threads or files behind")
  void closingCleansUp() throws Exception {
    var own = TestIdentityServer.start();
    var stopPoint = own.pause(Endpoint.KEY);
    var truststore = own.trust().truststore();
    var error = new AtomicReference<Throwable>();
    try (var customClient = own.trust().newClient()) {
      var running = customClient.sendAsync(HttpRequest.newBuilder(own.jwksAddress()).timeout(PATIENCE).build(),
          BodyHandlers.ofString()).whenComplete((response, cause) -> error.set(cause));
      assertThat(stopPoint.awaitRequests(1, PATIENCE)).isTrue();

      own.close();

      assertThat(running.handle((response, cause) -> cause != null).get(10, TimeUnit.SECONDS)).isTrue();
    }
    assertThat(truststore).doesNotExist();
    assertThat(own.runningThreads()).isZero();
  }

  // --- Helpers ------------------------------------------------------------------------------------------------------

  private record Response(int status, Map<String, Object> values) {
    String text(String name) {
      return (String) values.get(name);
    }

    /** Without values, because AssertJ may print the object on failures. */
    @Override
    public String toString() {
      return "Response[status=" + status + "]";
    }
  }

  private static final class LoginSetup {
    final String verifier = randomness();
    final String state = randomness();
    final String nonce = randomness();
    private final Map<String, String> request = new LinkedHashMap<>();

    LoginSetup() {
      request.put("response_type", "code");
      request.put("client_id", server.clientId());
      request.put("redirect_uri", REDIRECT_URI);
      request.put("scope", "openid profile");
      request.put("state", state);
      request.put("nonce", nonce);
      request.put("code_challenge", sha256(verifier));
      request.put("code_challenge_method", "S256");
    }

    LoginSetup with(String name, String value) {
      request.put(name, value);
      return this;
    }

    URI address() {
      return URI.create(server.authorizationAddress() + "?" + encoded(request));
    }
  }

  private static String code(LoginSetup authentication) {
    return parameter(server.logIn(authentication.address())).get("code");
  }

  private static Response loggedIn() throws Exception {
    var authentication = new LoginSetup();
    var response = redeem(code(authentication), authentication.verifier);
    assertThat(response.status).isEqualTo(200);
    return response;
  }

  private static Map<String, String> codeForm(String code, String verifier) {
    return new LinkedHashMap<>(Map.of("grant_type", "authorization_code", "code", code, "redirect_uri", REDIRECT_URI,
        "code_verifier", verifier));
  }

  private static Map<String, String> refreshForm(String token) {
    return new LinkedHashMap<>(Map.of("grant_type", "refresh_token", "refresh_token", token));
  }

  private static Response redeem(String code, String verifier) throws Exception {
    return send(server.tokenAddress(), codeForm(code, verifier), basic(), PATIENCE);
  }

  private static Response refresh(String token) throws Exception {
    return send(server.tokenAddress(), refreshForm(token), basic(), PATIENCE);
  }

  private static String basic() {
    return basic(server.clientSecretValue());
  }

  private static String basic(String secretText) {
    return "Basic " + Base64.getEncoder()
        .encodeToString((server.clientId() + ":" + secretText).getBytes(StandardCharsets.UTF_8));
  }

  private static HttpRequest request(URI address, Map<String, String> form, String proof, Duration limit) {
    var request = HttpRequest.newBuilder(address).timeout(limit)
        .header("Content-Type", "application/x-www-form-urlencoded")
        .POST(HttpRequest.BodyPublishers.ofString(encoded(form)));
    if (proof != null) {
      request.header("Authorization", proof);
    }
    return request.build();
  }

  private static Response send(URI address, Map<String, String> form, String proof, Duration limit)
      throws Exception {
    var response = client.send(request(address, form, proof, limit), BodyHandlers.ofString());
    var text = response.body();
    return new Response(response.statusCode(), text.isEmpty() ? new HashMap<>() : JSONObjectUtils.parse(text));
  }

  private static HttpResponse<String> fetch(URI address) throws Exception {
    return client.send(HttpRequest.newBuilder(address).timeout(PATIENCE).build(), BodyHandlers.ofString());
  }

  private static String encoded(Map<String, String> values) {
    return values.entrySet().stream()
        .map(e -> e.getKey() + "=" + URLEncoder.encode(e.getValue(), StandardCharsets.UTF_8))
        .collect(Collectors.joining("&"));
  }

  private static Map<String, String> parameter(URI address) {
    var values = new HashMap<String, String>();
    for (var pair : address.getRawQuery().split("&")) {
      var parts = pair.split("=", 2);
      values.put(parts[0], URLDecoder.decode(parts[1], StandardCharsets.UTF_8));
    }
    return values;
  }

  private static String randomness() {
    var bytes = new byte[32];
    new SecureRandom().nextBytes(bytes);
    return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
  }

  private static String sha256(String text) {
    try {
      return Base64.getUrlEncoder().withoutPadding()
          .encodeToString(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.US_ASCII)));
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
  }

  private static final class AdjustableClock extends Clock {
    private static final Instant START = Instant.parse("2026-12-30T12:00:00Z");
    private volatile Instant now = START;

    void advance(Duration duration) {
      now = now.plus(duration);
    }

    void rewind() {
      now = START;
    }

    @Override
    public Instant instant() {
      return now;
    }

    @Override
    public ZoneId getZone() {
      return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(ZoneId zone) {
      return this;
    }
  }
}
