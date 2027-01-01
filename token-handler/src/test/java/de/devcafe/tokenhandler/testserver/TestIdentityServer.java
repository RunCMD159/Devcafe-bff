package de.devcafe.tokenhandler.testserver;

import com.nimbusds.jose.util.JSONObjectUtils;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.ReadWriteLock;
import java.util.concurrent.locks.ReentrantReadWriteLock;

/**
 * <strong>For tests only.</strong> Small identity server over HTTPS with controllable errors, as a replacement for
 * Keycloak in Java tests (ADR 0004). It logs in without a password, keeps everything in memory and must never run
 * outside of tests. It listens on {@code 127.0.0.1} only.
 *
 * <pre>{@code
 * try (var idp = TestIdentityServer.start()) {
 *   idp.allowRedirectUri("https://app.example.com/bff/callback");
 *   URI redirectBack = idp.logIn(authorizationRequest);    // contains code and state
 *   var stopPoint = idp.pause(Endpoint.TOKEN);             // keep the refresh open
 *   stopPoint.awaitRequests(1, Duration.ofSeconds(5));
 *   stopPoint.releaseIt();
 *   idp.refreshCalls();
 * }
 * }</pre>
 *
 * <p>Clients trust the certificate via {@link #trust}. The class needs neither JUnit nor Spring and carries no Spring
 * annotations, so that no component scan picks it up.
 */
public final class TestIdentityServer implements AutoCloseable {

  private static final String REALM = "/realms/devcafe";
  private static final String CLIENT_ID = "bestell-bff";
  private static final String DEMO_REDIRECT_URI = "https://app.example.com/bff/callback";

  private static final List<String> METHODS = List.of("client_secret_basic", "client_secret_post");

  private volatile List<String> proofMethod = METHODS;
  private final String clientSecretValue = randomness();
  private final TokenIssuer output;
  private final TestCertificate certificate = TestCertificate.ofTestRun();
  private final Path directory;
  private final Trust trust;
  private final int port;

  private final Set<String> redirectAddresses = ConcurrentHashMap.newKeySet();
  private final Map<Endpoint, Disruption> disruptions = new ConcurrentHashMap<>();
  private final Map<Endpoint, Breakpoint> breakpoints = new ConcurrentHashMap<>();
  private final Map<Endpoint, AtomicInteger> calls = new EnumMap<>(Endpoint.class);
  private final AtomicInteger codeRedemptions = new AtomicInteger();
  private final AtomicInteger refreshCalls = new AtomicInteger();
  private final List<Call> log = new CopyOnWriteArrayList<>();
  private final List<Thread> threads = new CopyOnWriteArrayList<>();

  /** Only for the test of resetting: runs in the request directly before the entry into the log. */
  volatile Runnable beforeLogging = () -> {};

  /** Requests hold the read lock, resetting takes the write lock: this way it waits for all running ones. */
  private final ReadWriteLock running = new ReentrantReadWriteLock();

  private HttpsServer server;
  private ExecutorService executor;
  private boolean closed;

  private TestIdentityServer(Clock clock) {
    output = new TokenIssuer(clock);
    for (var endpoint : Endpoint.values()) {
      calls.put(endpoint, new AtomicInteger());
    }
    redirectAddresses.add(DEMO_REDIRECT_URI);
    try {
      directory = Files.createTempDirectory("test-identity-server");
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
    trust = new Trust(certificate.certificate(), directory.resolve("truststore.p12"), randomness());
    port = open(0);
  }

  public static TestIdentityServer start() {
    return start(Clock.systemUTC());
  }

  /** The clock determines issuance and expiry of codes and tokens, not the validity of the certificate. */
  public static TestIdentityServer start(Clock clock) {
    return new TestIdentityServer(clock);
  }

  // --- Addresses and credentials ------------------------------------------------------------------------------------

  public String issuer() {
    return "https://127.0.0.1:" + port + REALM;
  }

  public URI discoveryAddress() {
    return address(Endpoint.DISCOVERY);
  }

  public URI jwksAddress() {
    return address(Endpoint.KEY);
  }

  public URI authorizationAddress() {
    return address(Endpoint.AUTHORIZATION);
  }

  public URI tokenAddress() {
    return address(Endpoint.TOKEN);
  }

  public URI revocationAddress() {
    return address(Endpoint.REVOCATION);
  }

  public URI logoutAddress() {
    return address(Endpoint.LOGOUT);
  }

  private URI address(Endpoint endpoint) {
    return URI.create(issuer() + endpoint.path);
  }

  public String clientId() {
    return CLIENT_ID;
  }

  /** Random per server. */
  public String clientSecretValue() {
    return clientSecretValue;
  }

  public Trust trust() {
    return trust;
  }

  /**
   * Plays the browser at the authorization endpoint.
   *
   * @return the target of the redirect back with {@code code} or {@code error}
   * @throws IllegalStateException if the server does not redirect, for example with a foreign redirect address
   */
  public URI logIn(URI authorizationRequest) {
    try (var browser = trust.newClient()) {
      var response = browser.send(HttpRequest.newBuilder(authorizationRequest).timeout(Duration.ofSeconds(10)).build(),
          HttpResponse.BodyHandlers.discarding());
      return response.headers().firstValue("Location").map(URI::create).orElseThrow(
          () -> new IllegalStateException("No redirect back, status " + response.statusCode()));
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException(e);
    }
  }

  // --- Control ------------------------------------------------------------------------------------------------------

  /**
   * Redirect addresses are compared character by character. {@code https://app.example.com/bff/callback} is always
   * valid.
   */
  public void allowRedirectUri(String address) {
    redirectAddresses.add(address);
  }

  /** Applies to access and ID token of newly issued responses; default 60 seconds. */
  public void setAccessTokenLifetime(Duration lifetime) {
    output.setAccessTokenLifetime(lifetime);
  }

  /**
   * On by default: every refresh token is valid once. Off: the token stays valid and the response to a refresh contains
   * no new one.
   */
  public void setRotation(boolean a) {
    output.setRotation(a);
  }

  /** User of the following logins; default {@code anna}. */
  public void setUser(String id, String displayName) {
    output.setUser(id, displayName);
  }

  /**
   * Off by default. On: following logins of the same user continue the login session (same {@code sid}), like with the
   * single sign on cookie of Keycloak; revoking one of its refresh tokens then ends all of them.
   */
  public void setSingleSignOn(boolean on) {
    output.setSingleSignOn(on);
  }

  /** Ends all logins, like a lock by the administration: every refresh is rejected. */
  public void discardRefreshTokens() {
    output.discardRefreshTokens();
  }

  /** Offered methods for client authentication; {@code null} omits the entry from the discovery. */
  public void setProofMethod(List<String> method) {
    proofMethod = method;
  }

  /** Subsequent ID tokens name this issuer instead of the own one. */
  public void setIssuerInIdToken(String issuer) {
    output.setIssuerInIdToken(issuer);
  }

  /** Subsequent ID tokens have this defect. */
  public void setIdTokenFlaw(IdTokenFlaw flaw) {
    output.setIdTokenFlaw(flaw);
  }

  public void disrupt(Endpoint endpoint, Disruption disruption) {
    disruptions.put(endpoint, disruption);
  }

  /** Lifts disruption and breakpoint of the endpoint; paused requests end without a response. */
  public void clearDisruption(Endpoint endpoint) {
    var disruption = disruptions.remove(endpoint);
    if (disruption != null) {
      disruption.end.countDown();
    }
    var stopPoint = breakpoints.remove(endpoint);
    if (stopPoint != null) {
      stopPoint.discardOne();
    }
  }

  /** From now on all requests to the endpoint wait; for delaying and for hanging. */
  public Breakpoint pause(Endpoint endpoint) {
    var previous = breakpoints.remove(endpoint);
    if (previous != null) {
      previous.discardOne();
    }
    var stopPoint = new Breakpoint(thisOne -> breakpoints.remove(endpoint, thisOne));
    breakpoints.put(endpoint, stopPoint);
    return stopPoint;
  }

  /** Like {@link #pause} at the token endpoint, but for refreshes only: logins keep running meanwhile. */
  public Breakpoint pauseRefresh() {
    var stopPoint = pause(Endpoint.TOKEN);
    stopPoint.refreshOnly = true;
    return stopPoint;
  }

  /** Value of {@code expires_in} in following token responses, {@code null} omits the entry. */
  public void setExpiresIn(Object entry) {
    output.setExpiresIn(entry);
  }

  /**
   * For the time between two tests: disruptions, counters, codes, tokens and settings as after startup; a stopped
   * server runs again. Port, keys, certificate, client secret and allowed redirect addresses stay, because the
   * application in the test was started with them.
   *
   * <p>Waits for running requests, so that they change neither log nor counters or tokens of the next test.
   */
  public synchronized void reset() {
    // Release first, then wait: otherwise paused requests would never end.
    for (var endpoint : Endpoint.values()) {
      clearDisruption(endpoint);
    }
    running.writeLock().lock();
    try {
      calls.values().forEach(counter -> counter.set(0));
      codeRedemptions.set(0);
      refreshCalls.set(0);
      log.clear();
      output.reset();
      proofMethod = METHODS;
    } finally {
      running.writeLock().unlock();
    }
    if (server == null) {
      restart();
    }
  }

  /** Closes the port; tokens and counters are kept. */
  public synchronized void stop() {
    if (server == null) {
      return;
    }
    breakpoints.values().forEach(Breakpoint::discardOne);
    breakpoints.clear();
    server.stop(0);
    server = null;
    executor.shutdownNow();
    try {
      if (!executor.awaitTermination(10, TimeUnit.SECONDS)) {
        throw new IllegalStateException("Threads of the test server do not end");
      }
      for (var thread : threads) {
        thread.join(Duration.ofSeconds(10));
      }
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
    threads.removeIf(t -> !t.isAlive());
  }

  public synchronized void restart() {
    if (closed) {
      throw new IllegalStateException("The test server is closed");
    }
    if (server == null) {
      open(port);
    }
  }

  @Override
  public synchronized void close() {
    if (closed) {
      return;
    }
    stop();
    closed = true;
    try {
      Files.deleteIfExists(trust.truststore());
      Files.deleteIfExists(directory);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  // --- Observations -------------------------------------------------------------------------------------------------

  /** All requests that have arrived, including disrupted and still paused ones. */
  public int calls(Endpoint endpoint) {
    return calls.get(endpoint).get();
  }

  public int codeRedemptions() {
    return codeRedemptions.get();
  }

  /** Arrived requests with {@code grant_type=refresh_token}, independent of the result. */
  public int refreshCalls() {
    return refreshCalls.get();
  }

  public int revocationCalls() {
    return calls(Endpoint.REVOCATION);
  }

  public int validRefreshTokens() {
    return output.validRefreshTokens();
  }

  /** Answered calls in the order of the responses. */
  public List<Call> log() {
    return List.copyOf(log);
  }

  /**
   * Client secret and all issued codes and tokens, to search logs and responses for them. Never print them, not even in
   * error messages: only check with {@code contains} and assert the result as a boolean.
   */
  public List<String> secretValues() {
    var values = new ArrayList<String>();
    values.add(clientSecretValue);
    values.addAll(output.issuedValues());
    return values;
  }

  long runningThreads() {
    return threads.stream().filter(Thread::isAlive).count();
  }

  // --- HTTP ---------------------------------------------------------------------------------------------------------

  private synchronized int open(int requestedPort) {
    try {
      var renewed = HttpsServer.create(new InetSocketAddress("127.0.0.1", requestedPort), 0);
      renewed.setHttpsConfigurator(new HttpsConfigurator(certificate.serverContext()));
      // One thread per request, so that a hanging request does not block the others.
      executor = Executors.newCachedThreadPool(task -> {
        var thread = new Thread(task, "test-identity-server");
        thread.setDaemon(true);
        threads.add(thread);
        return thread;
      });
      renewed.setExecutor(executor);
      renewed.createContext("/", this::process);
      renewed.start();
      server = renewed;
      return renewed.getAddress().getPort();
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  private record Response(int status, Map<String, String> headerValue, String content, String error) {
    static Response json(int status, Map<String, ?> values) {
      return raw(status, JSONObjectUtils.toJSONString(values), (String) values.get("error"));
    }

    static Response raw(int status, String json, String error) {
      return new Response(status, Map.of("Content-Type", "application/json", "Cache-Control", "no-store"), json, error);
    }

    static Response error(int status, String code) {
      return json(status, Map.of("error", code));
    }

    static Response empty(int status) {
      return new Response(status, Map.of(), "", null);
    }
  }

  private record Request(Endpoint endpoint, String methode, Map<String, String> parameter, String authorization) {
  }

  private void process(HttpExchange x) throws IOException {
    running.readLock().lock();
    try {
      handle(x);
    } finally {
      running.readLock().unlock();
    }
  }

  private void handle(HttpExchange x) throws IOException {
    // Closed without a response means for the client: connection abort.
    try (x) {
      var endpoint = endpoint(x.getRequestURI().getPath());
      if (endpoint == null) {
        send(x, Response.empty(404));
        return;
      }
      var raw = "POST".equals(x.getRequestMethod())
          ? new String(x.getRequestBody().readNBytes(64 * 1024), StandardCharsets.UTF_8)
          : x.getRequestURI().getRawQuery();
      var request = new Request(endpoint, x.getRequestMethod(), parameter(raw),
          x.getRequestHeaders().getFirst("Authorization"));
      var grantType = endpoint == Endpoint.TOKEN ? request.parameter().get("grant_type") : null;
      var proof = endpoint == Endpoint.TOKEN || endpoint == Endpoint.REVOCATION ? proof(request)
          : Call.ClientProof.NONE_OF_THEM;
      var number = output.numberOf(request.parameter().getOrDefault(
          endpoint == Endpoint.REVOCATION ? "token" : "refresh_token", ""));

      // Count before disruption and breakpoint, so that hanging calls are visible too.
      calls.get(endpoint).incrementAndGet();
      if ("refresh_token".equals(grantType)) {
        refreshCalls.incrementAndGet();
      } else if ("authorization_code".equals(grantType)) {
        codeRedemptions.incrementAndGet();
      }

      var afterHeaders = disruptions.get(endpoint);
      if (afterHeaders != null && (afterHeaders.kind == Disruption.Kind.TRICKLE || afterHeaders.kind == Disruption.Kind.ABORT_AFTER_HEADERS)) {
        log.add(new Call(endpoint, grantType, proof, number, 200, null));
        sendIncomplete(x, afterHeaders);
        return;
      }

      Response response = null;
      var stopPoint = breakpoints.get(endpoint);
      if (stopPoint == null || stopPoint.refreshOnly && !"refresh_token".equals(grantType) || stopPoint.hold()) {
        response = respond(request);
      }
      beforeLogging.run();
      log.add(new Call(endpoint, grantType, proof, number, response == null ? 0 : response.status(),
          response == null ? null : response.error()));
      if (response != null) {
        send(x, response);
      }
    }
  }

  /** @return {@code null} for a connection abort */
  private Response respond(Request request) {
    var disruption = disruptions.get(request.endpoint());
    if (disruption != null) {
      return switch (disruption.kind) {
        case ABORT, ABORT_AFTER_HEADERS, TRICKLE -> null;
        case RESPONSE -> Response.raw(disruption.status, disruption.content, null);
        case FORWARDING -> new Response(302, Map.of("Location", disruption.content), "", null);
        case SERVER_ERROR -> Response.empty(disruption.status);
        case REJECTION -> request.endpoint() == Endpoint.AUTHORIZATION
            ? authorize(request.parameter(), disruption.errorCode)
            : Response.error(disruption.status, disruption.errorCode);
      };
    }
    var expectedMethod = switch (request.endpoint()) {
      case TOKEN, REVOCATION -> "POST";
      default -> "GET";
    };
    if (!expectedMethod.equals(request.methode())) {
      return Response.empty(405);
    }
    return switch (request.endpoint()) {
      case DISCOVERY -> discovery();
      case KEY -> Response.raw(200, output.keysAsJson(), null);
      case AUTHORIZATION -> authorize(request.parameter(), null);
      case TOKEN -> token(request);
      case REVOCATION -> revocation(request);
      case LOGOUT -> Response.empty(200);
    };
  }

  private Response discovery() {
    var values = new HashMap<String, Object>();
    values.put("issuer", issuer());
    values.put("authorization_endpoint", authorizationAddress().toString());
    values.put("token_endpoint", tokenAddress().toString());
    values.put("jwks_uri", jwksAddress().toString());
    values.put("revocation_endpoint", revocationAddress().toString());
    values.put("end_session_endpoint", logoutAddress().toString());
    values.put("response_types_supported", List.of("code"));
    values.put("grant_types_supported", List.of("authorization_code", "refresh_token"));
    values.put("subject_types_supported", List.of("public"));
    values.put("scopes_supported", List.of("openid", "profile"));
    values.put("id_token_signing_alg_values_supported", List.of("RS256"));
    values.put("code_challenge_methods_supported", List.of("S256"));
    if (proofMethod != null) {
      values.put("token_endpoint_auth_methods_supported", proofMethod);
    }
    values.put("revocation_endpoint_auth_methods_supported", List.of("client_secret_basic", "client_secret_post"));
    return Response.json(200, values);
  }

  private Response authorize(Map<String, String> p, String forcedError) {
    var redirectAddress = p.getOrDefault("redirect_uri", "");
    // Never redirect for an unknown client or target, otherwise the server would be an open redirector.
    if (!CLIENT_ID.equals(p.get("client_id")) || !redirectAddresses.contains(redirectAddress)) {
      return Response.error(400, "invalid_request");
    }
    var error = forcedError;
    if (error == null) {
      if (!"code".equals(p.get("response_type"))) {
        error = "unsupported_response_type";
      } else if (!List.of(p.getOrDefault("scope", "").split(" ")).contains("openid")) {
        error = "invalid_scope";
      } else if (p.getOrDefault("state", "").isEmpty() || p.getOrDefault("nonce", "").isEmpty()
          || p.getOrDefault("code_challenge", "").isEmpty() || !"S256".equals(p.get("code_challenge_method"))) {
        error = "invalid_request";
      }
    }
    var target = new StringBuilder(redirectAddress).append(redirectAddress.contains("?") ? '&' : '?');
    if (error == null) {
      target.append("code=").append(output.newCode(p.get("code_challenge"), p.get("nonce"), redirectAddress));
    } else {
      target.append("error=").append(encoded(error));
    }
    if (p.containsKey("state")) {
      target.append("&state=").append(encoded(p.get("state")));
    }
    return new Response(302, Map.of("Location", target.toString(), "Cache-Control", "no-store"), "", error);
  }

  private Response token(Request request) {
    if (!clientAuthenticated(request)) {
      return Response.error(401, "invalid_client");
    }
    var p = request.parameter();
    var response = switch (p.getOrDefault("grant_type", "")) {
      case "authorization_code" -> output.redeemCode(p.getOrDefault("code", ""), p.get("redirect_uri"),
          p.getOrDefault("code_verifier", ""), issuer(), CLIENT_ID);
      case "refresh_token" -> output.refresh(p.getOrDefault("refresh_token", ""), issuer(), CLIENT_ID);
      default -> Map.<String, Object>of("error", "unsupported_grant_type");
    };
    if (response == null) {
      return Response.error(400, "invalid_grant");
    }
    return Response.json(response.containsKey("error") ? 400 : 200, response);
  }

  /** RFC 7009: an unknown token also yields 200. */
  private Response revocation(Request request) {
    if (!clientAuthenticated(request)) {
      return Response.error(401, "invalid_client");
    }
    var token = request.parameter().get("token");
    if (token == null) {
      return Response.error(400, "invalid_request");
    }
    output.revoke(token);
    return Response.empty(200);
  }

  private static Call.ClientProof proof(Request request) {
    if (request.authorization() != null && request.authorization().startsWith("Basic ")) {
      return Call.ClientProof.BASIC;
    }
    return request.parameter().containsKey("client_secret") ? Call.ClientProof.FORM
        : Call.ClientProof.NONE_OF_THEM;
  }

  private boolean clientAuthenticated(Request request) {
    var p = request.parameter();
    return switch (proof(request)) {
      // Exactly one method per request (RFC 6749 2.3).
      case BASIC -> !p.containsKey("client_secret") && basicMatches(request.authorization().substring(6));
      case FORM -> request.authorization() == null && CLIENT_ID.equals(p.get("client_id"))
          && secretMatches(p.get("client_secret"));
      case NONE_OF_THEM -> false;
    };
  }

  private boolean basicMatches(String encoded) {
    try {
      var parts = new String(Base64.getDecoder().decode(encoded), StandardCharsets.UTF_8).split(":", 2);
      // RFC 6749 2.3.1: id and secret are additionally form-encoded before Base64.
      return parts.length == 2 && CLIENT_ID.equals(URLDecoder.decode(parts[0], StandardCharsets.UTF_8))
          && secretMatches(URLDecoder.decode(parts[1], StandardCharsets.UTF_8));
    } catch (IllegalArgumentException e) {
      return false;
    }
  }

  private boolean secretMatches(String presented) {
    // Comparison in constant time, as a real server has to do it.
    return MessageDigest.isEqual(clientSecretValue.getBytes(StandardCharsets.UTF_8),
        presented.getBytes(StandardCharsets.UTF_8));
  }

  private static Endpoint endpoint(String path) {
    for (var endpoint : Endpoint.values()) {
      if (path.equals(REALM + endpoint.path)) {
        return endpoint;
      }
    }
    return null;
  }

  // The announced length is never reached.
  private static void sendIncomplete(HttpExchange x, Disruption disruption) throws IOException {
    x.getResponseHeaders().set("Content-Type", "application/json");
    x.sendResponseHeaders(200, 10_000);
    var from = x.getResponseBody();
    from.write('{');
    from.flush();
    if (disruption.kind == Disruption.Kind.TRICKLE) {
      try {
        // The end is reached after at most 20 seconds even without a reset.
        for (var i = 0; i < 200 && !disruption.end.await(100, TimeUnit.MILLISECONDS); i++) {
          from.write(' ');
          from.flush();
        }
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
      }
    }
  }

  private static void send(HttpExchange x, Response response) throws IOException {
    response.headerValue().forEach(x.getResponseHeaders()::set);
    var data = response.content().getBytes(StandardCharsets.UTF_8);
    x.sendResponseHeaders(response.status(), data.length == 0 ? -1 : data.length);
    if (data.length > 0) {
      x.getResponseBody().write(data);
    }
  }

  private static Map<String, String> parameter(String encoded) {
    var values = new HashMap<String, String>();
    if (encoded != null) {
      for (var pair : encoded.split("&")) {
        var parts = pair.split("=", 2);
        try {
          values.put(URLDecoder.decode(parts[0], StandardCharsets.UTF_8),
              parts.length > 1 ? URLDecoder.decode(parts[1], StandardCharsets.UTF_8) : "");
        } catch (IllegalArgumentException e) {
          // Broken encoding: discard the parameters without taking the value into a message.
        }
      }
    }
    return values;
  }

  private static String encoded(String value) {
    return URLEncoder.encode(value, StandardCharsets.UTF_8);
  }

  /** 256 bits, as Base64url. */
  static String randomness() {
    var bytes = new byte[32];
    new SecureRandom().nextBytes(bytes);
    return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
  }
}
