package de.devcafe.tokenhandler.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import de.devcafe.tokenhandler.SessionStore;
import de.devcafe.tokenhandler.testserver.Call;
import de.devcafe.tokenhandler.testserver.Disruption;
import de.devcafe.tokenhandler.testserver.Endpoint;
import de.devcafe.tokenhandler.testserver.IdTokenFlaw;
import de.devcafe.tokenhandler.testserver.TestIdentityServer;
import java.io.IOException;
import java.net.URI;
import java.net.URLDecoder;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Collectors;
import javax.net.ssl.SSLContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientService;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

/** Login and callback over real HTTP, with the test identity server via HTTPS. */
@SpringBootTest(classes = TestApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(LoginTest.Trusted.class)
@ExtendWith(OutputCaptureExtension.class)
class LoginTest extends HttpTest {

  private static final String REDIRECT_URI = "https://app.example.com/bff/callback";
  // Lives until the end of the JVM: the cached context needs it for that long.
  private static final TestIdentityServer IDP = TestIdentityServer.start();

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
    registry.add("token-handler.redirect-uri", () -> REDIRECT_URI);
  }

  @Autowired
  ApplicationContext context;

  /** The real store whose calls can be made to fail in individual cases. */
  @MockitoSpyBean
  SessionStore disruptedStore;

  /** Everything the application has sent to the browser. */
  private final List<String> sent = new ArrayList<>();

  /** A started login: cookie and target at the identity server. */
  private record Start(String cookie, URI target) {
    Map<String, String> parameter() {
      return LoginTest.parameter(target);
    }
  }

  @BeforeEach
  void fresh() {
    IDP.reset();
  }

  private static Map<String, String> parameter(URI address) {
    var values = new LinkedHashMap<String, String>();
    for (var pair : address.getRawQuery().split("&")) {
      var parts = pair.split("=", 2);
      values.put(parts[0], URLDecoder.decode(parts[1], StandardCharsets.UTF_8));
    }
    return values;
  }

  private static URI withParameter(URI address, String name, String value) {
    var text = address.toString().replaceFirst("([?&]" + name + "=)[^&]*", "$1" + value);
    assertThat(text.equals(address.toString())).isFalse();
    return URI.create(text);
  }

  private HttpResponse<String> remember(HttpResponse<String> response) {
    sent.add(response.headers().map() + response.body());
    return response;
  }

  private static String cookie(HttpResponse<?> response, String name) {
    return response.headers().allValues("Set-Cookie").stream().filter(c -> c.startsWith(name + "="))
        .findFirst().orElseThrow();
  }

  private static String value(String cookie) {
    return cookie.substring(cookie.indexOf('=') + 1, cookie.indexOf(';'));
  }

  private Start begin() throws Exception {
    var response = remember(send("GET", "/bff/login", null));
    assertThat(response.statusCode()).isEqualTo(302);
    return new Start(value(cookie(response, "__Host-login")),
        URI.create(response.headers().firstValue("Location").orElseThrow()));
  }

  /** The browser follows the redirect back of the identity server. */
  private HttpResponse<String> returnTrip(URI target, String loginCookie, String session)
      throws IOException, InterruptedException {
    var cookies = new ArrayList<String>();
    if (loginCookie != null) {
      cookies.add("__Host-login=" + loginCookie);
    }
    if (session != null) {
      cookies.add("__Host-session=" + session);
    }
    var path = target.getRawPath() + (target.getRawQuery() == null ? "" : "?" + target.getRawQuery());
    return remember(cookies.isEmpty() ? send("GET", path, null)
        : send("GET", path, null, "Cookie", String.join("; ", cookies)));
  }

  private void aborted(HttpResponse<String> response, int status) {
    assertThat(response.statusCode()).isEqualTo(status);
    assertThat(response.body()).matches("\\{\"title\":\"[A-Za-z ]+\",\"status\":" + status + "}");
    assertThat(response.headers().allValues("Set-Cookie")).noneMatch(c -> c.startsWith("__Host-session"));
    assertThat(response.headers().firstValue("Cache-Control")).hasValue("no-store");
    assertThat(response.headers().firstValue("Referrer-Policy")).hasValue("no-referrer");
  }

  // --- Start login (REQ-025) ----------------------------------------------------------------------------------------

  @Test
  @DisplayName("REQ-025: /bff/login redirects to the identity server with authorization code, PKCE S256, state and nonce")
  void forwarding() throws Exception {
    var response = send("GET", "/bff/login", null, "X-Forwarded-Host", "evil.example.org");

    assertThat(response.statusCode()).isEqualTo(302);
    var target = URI.create(response.headers().firstValue("Location").orElseThrow());
    assertThat(target.toString()).startsWith(IDP.authorizationAddress() + "?");
    var p = parameter(target);
    assertThat(p).containsEntry("response_type", "code").containsEntry("code_challenge_method", "S256")
        .containsEntry("client_id", IDP.clientId()).containsEntry("redirect_uri", REDIRECT_URI)
        .containsKeys("state", "nonce", "code_challenge").doesNotContainKey("code_verifier");
    assertThat(p.get("scope").split(" ")).contains("openid", "profile");
    assertThat(response.headers().firstValue("Cache-Control")).hasValue("no-store");
    assertThat(response.headers().firstValue("Referrer-Policy")).hasValue("no-referrer");
  }

  @Test
  @DisplayName("REQ-025: The response sets __Host-login and contains no PKCE verifier")
  void loginCookie() throws Exception {
    var response = send("GET", "/bff/login", null);

    var cookie = cookie(response, "__Host-login");
    assertThat(cookie).contains("Secure", "HttpOnly", "SameSite=Strict", "Path=/", "Max-Age=600")
        .doesNotContain("Domain");
    assertThat(response.headers().allValues("Set-Cookie")).hasSize(1);
    assertThat(response.body()).isEmpty();
    assertThat(response.headers().map().toString()).doesNotContain("code_verifier");
  }

  // --- Complete login (REQ-026, REQ-029) ----------------------------------------------------------------------------

  @Test
  @DisplayName("REQ-026: A valid callback yields 303 to the start page, sets the session and deletes __Host-login")
  void success() throws Exception {
    var start = begin();

    var response = returnTrip(IDP.logIn(start.target()), start.cookie(), null);

    assertThat(response.statusCode()).isEqualTo(303);
    assertThat(response.headers().firstValue("Location")).hasValue("/");
    assertThat(response.headers().firstValue("Cache-Control")).hasValue("no-store");
    assertThat(response.headers().firstValue("Referrer-Policy")).hasValue("no-referrer");
    assertThat(cookie(response, "__Host-login")).contains("Max-Age=0");
    var session = cookie(response, "__Host-session");
    assertThat(session).contains("Secure", "HttpOnly", "SameSite=Strict", "Path=/").doesNotContain("Domain", "Max-Age");

    var content = store.read(value(session)).orElseThrow();
    assertThat(content.client().getRefreshToken() != null).isTrue();
    assertThat(IDP.secretValues().contains(content.idToken())).isTrue();
    var user = withHeader("GET", "/bff/user", value(session));
    assertThat(user.body()).isEqualTo("{\"anzeigename\":\"Anna Beispiel\"}");
    assertThat(IDP.codeRedemptions()).isEqualTo(1);
    // No second store for tokens next to the session.
    assertThat(context.getBeanNamesForType(OAuth2AuthorizedClientService.class)).isEmpty();
  }

  @Test
  @DisplayName("REQ-026: The session set before the login is invalid afterwards")
  void oldSession() throws Exception {
    var old = logIn();
    var start = begin();

    var response = returnTrip(IDP.logIn(start.target()), start.cookie(), old);

    var renewed = value(cookie(response, "__Host-session"));
    assertThat(renewed.equals(old)).isFalse();
    assertThat(withHeader("GET", "/bff/user", old).statusCode()).isEqualTo(401);
    assertThat(withHeader("GET", "/bff/user", renewed).statusCode()).isEqualTo(200);
  }

  @Test
  @DisplayName("REQ-029: No response of login, callback and user contains a token")
  void noTokens() throws Exception {
    var start = begin();
    var response = returnTrip(IDP.logIn(start.target()), start.cookie(), null);
    remember(withHeader("GET", "/bff/user", value(cookie(response, "__Host-session"))));

    var everything = String.join("\n", sent);
    assertThat(IDP.secretValues()).hasSizeGreaterThan(3);
    assertThat(IDP.secretValues().stream().noneMatch(everything::contains)).isTrue();
  }

  // --- Invalid callback (REQ-027) -----------------------------------------------------------------------------------

  @Test
  @DisplayName("REQ-027: A missing or wrong state and a foreign cookie yield 400 and do not use up the login")
  void wrongState() throws Exception {
    var start = begin();
    var target = IDP.logIn(start.target());
    var old = logIn();

    var code = parameter(target).get("code");
    aborted(returnTrip(URI.create(REDIRECT_URI + "?code=" + code), start.cookie(), old), 400);
    aborted(returnTrip(withParameter(target, "state", "wrong"), start.cookie(), old), 400);
    aborted(returnTrip(target, null, old), 400);
    aborted(returnTrip(target, randomness(), old), 400);
    aborted(returnTrip(URI.create(REDIRECT_URI), start.cookie(), old), 400);
    assertThat(IDP.codeRedemptions()).isZero();
    // A foreign callback logs nobody out.
    assertThat(withHeader("GET", "/bff/user", old).statusCode()).isEqualTo(200);

    assertThat(returnTrip(target, start.cookie(), null).statusCode()).isEqualTo(303);
  }

  @Test
  @DisplayName("REQ-027: An already used state yields 400 without a session")
  void usedState() throws Exception {
    var start = begin();
    var target = IDP.logIn(start.target());
    assertThat(returnTrip(target, start.cookie(), null).statusCode()).isEqualTo(303);

    aborted(returnTrip(target, start.cookie(), null), 400);
    assertThat(IDP.codeRedemptions()).isEqualTo(1);
  }

  @Test
  @DisplayName("REQ-027: An expired login yields 400")
  void expired() throws Exception {
    var start = begin();
    var target = IDP.logIn(start.target());
    clock.ahead(Duration.ofMinutes(10));

    aborted(returnTrip(target, start.cookie(), null), 400);
    assertThat(IDP.codeRedemptions()).isZero();
  }

  @Test
  @DisplayName("REQ-027: A second login in the same browser replaces the cookie, the first callback yields 400")
  void secondTab() throws Exception {
    var firstOne = begin();
    var secondOne = begin();

    aborted(returnTrip(IDP.logIn(firstOne.target()), secondOne.cookie(), null), 400);
    assertThat(returnTrip(IDP.logIn(secondOne.target()), secondOne.cookie(), null).statusCode()).isEqualTo(303);
  }

  @Test
  @DisplayName("REQ-027: An error response of the identity server yields 400, also with a foreign state")
  void errorResponse() throws Exception {
    IDP.disrupt(Endpoint.AUTHORIZATION, Disruption.rejection("access_denied"));
    var start = begin();
    var target = IDP.logIn(start.target());
    assertThat(parameter(target)).containsEntry("error", "access_denied");

    aborted(returnTrip(withParameter(target, "state", "foreign"), start.cookie(), null), 400);
    aborted(returnTrip(target, start.cookie(), null), 400);
    assertThat(IDP.calls(Endpoint.TOKEN)).isZero();
  }

  @ParameterizedTest
  @ValueSource(strings = {"nonce", "code_challenge"})
  @DisplayName("REQ-027: If the nonce or the PKCE verifier does not match the login, no session is created")
  void bound(String name) throws Exception {
    var start = begin();
    var tampered = withParameter(start.target(), name, randomness());

    aborted(returnTrip(IDP.logIn(tampered), start.cookie(), null), 400);
    assertThat(IDP.codeRedemptions()).isEqualTo(1);
  }

  @Test
  @DisplayName("REQ-027: A rejected code yields 400 and the response does not name it")
  void rejectedCode() throws Exception {
    var start = begin();
    var wrong = randomness();

    var response = returnTrip(withParameter(IDP.logIn(start.target()), "code", wrong), start.cookie(), null);

    aborted(response, 400);
    assertThat(response.body().contains(wrong)).isFalse();
  }

  @ParameterizedTest
  @ValueSource(strings = {"code", "state", "error"})
  @DisplayName("REQ-027: Repeated parameters at the callback yield 400 without redeeming the code")
  void repeatedly(String name) throws Exception {
    var start = begin();
    var target = IDP.logIn(start.target());
    var value = name.equals("error") ? "a&error=b" : parameter(target).get(name);

    aborted(returnTrip(URI.create(target + "&" + name + "=" + value), start.cookie(), null), 400);
    assertThat(IDP.codeRedemptions()).isZero();
  }

  @ParameterizedTest
  @ValueSource(strings = {"POST", "PUT", "DELETE"})
  @DisplayName("REQ-027: At the callback only GET counts, everything else yields 400")
  void otherMethod(String methode) throws Exception {
    var start = begin();
    var target = IDP.logIn(start.target());

    var response = send(methode, target.getRawPath() + "?" + target.getRawQuery(), null, "Cookie",
        "__Host-login=" + start.cookie());

    aborted(response, 400);
    assertThat(IDP.codeRedemptions()).isZero();
  }

  // --- Identity server unreachable (seam for T-031) -----------------------------------------------------------------

  @Test
  @DirtiesContext(methodMode = DirtiesContext.MethodMode.BEFORE_METHOD)
  @DisplayName("REQ-025: The metadata is only loaded at login, a failure is not cached")
  void metadataOnlyAtLogin() throws Exception {
    assertThat(IDP.calls(Endpoint.DISCOVERY)).isZero();
    IDP.disrupt(Endpoint.DISCOVERY, Disruption.serverError(500));
    var response = send("GET", "/bff/login", null);
    aborted(response, 503);
    assertThat(response.headers().allValues("Set-Cookie")).isEmpty();
    IDP.clearDisruption(Endpoint.DISCOVERY);
    IDP.stop();
    aborted(send("GET", "/bff/login", null), 503);
    IDP.restart();

    begin();
    begin();
    assertThat(IDP.calls(Endpoint.DISCOVERY)).isEqualTo(2);
  }

  @ParameterizedTest
  @ValueSource(strings = {"TOKEN", "KEY"})
  @DirtiesContext(methodMode = DirtiesContext.MethodMode.BEFORE_METHOD)
  @DisplayName("REQ-027: If the connection breaks at the callback, 503 follows without a session")
  void abort(String endpoint) throws Exception {
    var start = begin();
    var target = IDP.logIn(start.target());
    IDP.disrupt(Endpoint.valueOf(endpoint), Disruption.connectionAbort());

    aborted(returnTrip(target, start.cookie(), null), 503);
  }

  // --- Disruptions (REQ-027, REQ-041) -------------------------------------------------------------------------------

  private static Disruption disruption(String kind) {
    return switch (kind) {
      case "500" -> Disruption.serverError(500);
      case "503" -> Disruption.serverError(503);
      case "abort" -> Disruption.abortAfterHeaders();
      default -> Disruption.trickle();
    };
  }

  @ParameterizedTest
  @CsvSource({"TOKEN,500", "TOKEN,503", "TOKEN,abort", "TOKEN,trickle", "KEY,500", "KEY,abort"})
  @DirtiesContext(methodMode = DirtiesContext.MethodMode.BEFORE_METHOD)
  @DisplayName("REQ-041: 5xx, abort or hanging in the middle of the response yield 503 without a session at the callback")
  void halfResponse(String endpoint, String kind) throws Exception {
    var start = begin();
    var target = IDP.logIn(start.target());
    IDP.disrupt(Endpoint.valueOf(endpoint), disruption(kind));
    var startNanos = System.nanoTime();

    aborted(returnTrip(target, start.cookie(), null), 503);
    assertThat(Duration.ofNanos(System.nanoTime() - startNanos)).isLessThan(Duration.ofSeconds(6));
  }

  @ParameterizedTest
  @ValueSource(strings = {"TOKEN", "KEY"})
  @DirtiesContext(methodMode = DirtiesContext.MethodMode.BEFORE_METHOD)
  @DisplayName("REQ-027: Redirects of the identity server are not followed, no session is created")
  void noRedirect(String endpoint) throws Exception {
    var start = begin();
    var target = IDP.logIn(start.target());
    IDP.disrupt(Endpoint.valueOf(endpoint), Disruption.forwarding(IDP.logoutAddress()));

    var response = returnTrip(target, start.cookie(), null);

    assertThat(response.statusCode()).isIn(400, 503);
    assertThat(response.headers().allValues("Set-Cookie")).noneMatch(c -> c.startsWith("__Host-session"));
    assertThat(IDP.calls(Endpoint.LOGOUT)).isZero();
  }

  @Test
  @DisplayName("REQ-027: An ID token of another issuer yields 400 without a session")
  void foreignIssuer() throws Exception {
    var start = begin();
    var target = IDP.logIn(start.target());
    IDP.setIssuerInIdToken("https://foreign.example.org/realms/devcafe");

    aborted(returnTrip(target, start.cookie(), null), 400);
    assertThat(IDP.codeRedemptions()).isEqualTo(1);
  }

  @ParameterizedTest
  @EnumSource(IdTokenFlaw.class)
  @DisplayName("REQ-027: An ID token with a wrong signature, audience or nonce, or an expired one, yields 400")
  void flawedIdToken(IdTokenFlaw flaw) throws Exception {
    var start = begin();
    var target = IDP.logIn(start.target());
    IDP.setIdTokenFlaw(flaw);

    aborted(returnTrip(target, start.cookie(), null), 400);
    assertThat(IDP.codeRedemptions()).isEqualTo(1);
    verify(disruptedStore, never()).create(anyString(), any());
  }

  @ParameterizedTest
  @CsvSource({"client_secret_post,FORM", "'client_secret_post client_secret_basic',BASIC", "-,BASIC"})
  @DirtiesContext(methodMode = DirtiesContext.MethodMode.BEFORE_METHOD)
  @DisplayName("REQ-026: The client authenticates the way the server offers, preferably with Basic")
  void proofMethod(String offered, Call.ClientProof expected) throws Exception {
    IDP.setProofMethod(offered.equals("-") ? null : List.of(offered.split(" ")));
    var start = begin();

    var response = returnTrip(IDP.logIn(start.target()), start.cookie(), null);

    assertThat(response.statusCode()).isEqualTo(303);
    assertThat(IDP.log()).filteredOn(a -> a.endpoint() == Endpoint.TOKEN).extracting(Call::proof)
        .containsExactly(expected);
  }

  @ParameterizedTest
  @ValueSource(strings = {"none", "private_key_jwt", "client_secret_jwt"})
  @DirtiesContext(methodMode = DirtiesContext.MethodMode.BEFORE_METHOD)
  @DisplayName("REQ-026: If the server offers neither Basic nor Post, no login starts")
  void unknownMethod(String offered) throws Exception {
    IDP.setProofMethod(List.of(offered));

    var response = send("GET", "/bff/login", null);

    aborted(response, 503);
    assertThat(response.headers().allValues("Set-Cookie")).isEmpty();
  }

  // --- Disrupted store (REQ-026) ------------------------------------------------------------------------------------

  @ParameterizedTest
  @ValueSource(strings = {"create", "delete"})
  @DisplayName("REQ-026: If the store fails at the callback, 503, one log entry and no new session follow")
  void disruptedStore(String step, CapturedOutput log) throws Exception {
    var old = logIn();
    var start = begin();
    var target = IDP.logIn(start.target());
    var newOne = new CopyOnWriteArrayList<String>();
    doAnswer(call -> {
      newOne.add(call.getArgument(0));
      call.callRealMethod();
      if (step.equals("create")) {
        // The entry is already stored, and the message names the id.
        throw new IllegalStateException("Error while " + call.getArgument(0));
      }
      return null;
    }).when(disruptedStore).create(anyString(), any());
    if (step.equals("delete")) {
      doThrow(new IllegalStateException("Error while " + old)).when(disruptedStore).delete(old);
    }
    var before = log.getAll().length();

    aborted(returnTrip(target, start.cookie(), old), 503);

    assertThat(newOne).hasSize(1);
    assertThat(store.read(newOne.get(0)).isEmpty()).isTrue();
    var entries = log.getAll().substring(before);
    assertThat(entries.lines().filter(z -> z.contains(" WARN ") || z.contains(" ERROR ")).count()).isEqualTo(1);
    assertThat(entries.contains(newOne.get(0)) || entries.contains(old)).isFalse();
  }

  // --- Log (NFR-016) ------------------------------------------------------------------------------------------------

  @Test
  @DisplayName("NFR-016: Every failed login produces exactly one log entry, no log contains secret values")
  void log(CapturedOutput log) throws Exception {
    var secretValue = new ArrayList<String>();
    var start = begin();
    var target = IDP.logIn(start.target());
    var response = returnTrip(target, start.cookie(), null);
    var session = value(cookie(response, "__Host-session"));
    secretValue.addAll(List.of(start.cookie(), start.parameter().get("state"), start.parameter().get("nonce"), session));
    var before = log.getAll().length();

    var secondOne = begin();
    var rejected = randomness();
    secretValue.addAll(List.of(secondOne.cookie(), rejected, secondOne.parameter().get("state")));
    var secondTarget = IDP.logIn(secondOne.target());
    returnTrip(withParameter(secondTarget, "state", rejected), secondOne.cookie(), session);
    returnTrip(withParameter(secondTarget, "code", rejected), secondOne.cookie(), session);
    returnTrip(URI.create(REDIRECT_URI + "?error=" + rejected + "&state=" + rejected), secondOne.cookie(), session);
    returnTrip(URI.create(REDIRECT_URI + "?code=a&code=" + rejected), secondOne.cookie(), session);

    var renewed = log.getAll().substring(before);
    assertThat(renewed.lines().filter(z -> z.contains("Login failed")).count()).isEqualTo(4);
    assertThat(renewed.lines().filter(z -> z.contains(" WARN ") || z.contains(" ERROR ")).count()).isEqualTo(4);
    secretValue.addAll(IDP.secretValues());
    var everything = log.getAll();
    assertThat(secretValue.stream().noneMatch(everything::contains)).isTrue();
    assertThat(everything.lines().filter(z -> z.contains("code_verifier")).collect(Collectors.toList()).isEmpty()).isTrue();
  }
}
