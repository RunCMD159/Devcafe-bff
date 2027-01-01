package de.devcafe.tokenhandler.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpResponse;
import java.time.Duration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

@SpringBootTest(classes = TestApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {
        "token-handler.issuer=https://127.0.0.1:1/realms/devcafe",
        "token-handler.client-id=bestell-bff",
        "token-handler.client-secret=test-only",
        "token-handler.redirect-uri=https://app.example.com/bff/callback"})
@ExtendWith(OutputCaptureExtension.class)
class ProtectionTest extends HttpTest {

  private static void isProblem(HttpResponse<String> response, int status) {
    assertThat(response.statusCode()).isEqualTo(status);
    assertThat(response.headers().firstValue("Content-Type")).hasValueSatisfying(
        t -> assertThat(t).startsWith("application/problem+json"));
    // Only title and status, no internals.
    assertThat(response.body()).matches("\\{\"title\":\"[A-Za-z ]+\",\"status\":" + status + "}");
  }

  private static void notCacheable(HttpResponse<?> response) {
    assertThat(response.headers().allValues("Cache-Control")).singleElement().asString().contains("no-store");
  }

  // --- CSRF header (REQ-034) ----------------------------------------------------------------------------------------

  @ParameterizedTest
  @CsvSource({
      "GET,/api/bestellungen", "POST,/api/bestellungen", "PUT,/api/bestellungen", "PATCH,/api/bestellungen",
      "DELETE,/api/bestellungen", "OPTIONS,/api/bestellungen", "GET,/bff/user", "POST,/bff/logout",
      "GET,/bff/unknown", "GET,/api"})
  @DisplayName("REQ-034: With a session but without the X-CSRF header every method answers with 403")
  void withoutHeader(String methode, String path) throws Exception {
    var response = send(methode, path, logIn());

    isProblem(response, 403);
    notCacheable(response);
    assertThat(response.headers().firstValue("Set-Cookie")).isEmpty();
    assertThat(targets.arrived).hasValue(0);
  }

  @Test
  @DisplayName("REQ-034: HEAD without the X-CSRF header is rejected as well")
  void headRequest() throws Exception {
    assertThat(send("HEAD", "/api/bestellungen", logIn()).statusCode()).isEqualTo(403);
    assertThat(targets.arrived).hasValue(0);
  }

  @ParameterizedTest
  @ValueSource(strings = {"0", "true", "11", ""})
  @DisplayName("REQ-034: A value other than 1 is rejected")
  void wrongValue(String value) throws Exception {
    var id = logIn();

    isProblem(send("GET", "/api/bestellungen", id, "X-CSRF", value), 403);
    isProblem(send("GET", "/bff/user", id, "X-CSRF", value), 403);
    isProblem(send("POST", "/bff/logout", id, "X-CSRF", value), 403);
    assertThat(targets.arrived).hasValue(0);
  }

  @Test
  @DisplayName("REQ-034: A duplicate header with a differing value is rejected")
  void duplicateHeader() throws Exception {
    isProblem(send("GET", "/api/bestellungen", logIn(), "X-CSRF", "1", "X-CSRF", "0"), 403);
  }

  @Test
  @DisplayName("REQ-034: A method override does not bypass the check")
  void methodOverride() throws Exception {
    isProblem(send("POST", "/api/bestellungen", logIn(), "X-HTTP-Method-Override", "GET",
        "Content-Type", "application/x-www-form-urlencoded"), 403);
    assertThat(targets.arrived).hasValue(0);
  }

  @ParameterizedTest
  @CsvSource({
      "https://boese.example.org,/api/bestellungen", "https://gegenbeispiel.example.com,/api/bestellungen",
      "https://gegenbeispiel.example.com,/bff/user", "https://gegenbeispiel.example.com,/bff/logout",
      "https://gegenbeispiel.example.com,/bff/login", "https://gegenbeispiel.example.com,/eigen"})
  @DisplayName("REQ-034: A CORS preflight of foreign origins gets no permission, not even from neighbouring subdomains")
  void preflight(String origin, String path) throws Exception {
    for (var id : new String[] {null, logIn()}) {
      var response = send("OPTIONS", path, id, "Origin", origin, "Access-Control-Request-Method", "POST",
          "Access-Control-Request-Headers", "x-csrf");

      assertThat(response.statusCode()).isBetween(401, 404);
      assertThat(response.headers().map().keySet()).noneMatch(n -> n.toLowerCase().startsWith("access-control-"));
    }
    assertThat(targets.arrived).hasValue(0);
  }

  // --- Session and order (REQ-033, REQ-030, REQ-031) -----------------------------------------------------------------

  @ParameterizedTest
  @CsvSource({"GET,/api/bestellungen", "POST,/api/bestellungen", "GET,/api/unknown", "GET,/bff/user",
      "POST,/bff/logout", "OPTIONS,/api/bestellungen", "POST,/bff/login"})
  @DisplayName("REQ-033: Without a session every request answers with 401, with and without header, without Set-Cookie")
  void withoutSession(String methode, String path) throws Exception {
    for (var response : java.util.List.of(send(methode, path, null), withHeader(methode, path, null))) {
      isProblem(response, 401);
      notCacheable(response);
      assertThat(response.headers().firstValue("Set-Cookie")).isEmpty();
    }
    assertThat(targets.arrived).hasValue(0);
  }

  @Test
  @DisplayName("REQ-033: First the session, then the header, finally the target")
  void order() throws Exception {
    var id = logIn();

    isProblem(send("GET", "/api/unknown", null), 401);
    isProblem(send("GET", "/api/unknown", id), 403);
    var unknown = withHeader("GET", "/api/unknown", id);
    assertThat(unknown.statusCode()).isEqualTo(404);
    notCacheable(unknown);
  }

  @Test
  @DisplayName("REQ-033: With session and header the request reaches the target")
  void allowed() throws Exception {
    var response = withHeader("GET", "/api/bestellungen", logIn());

    assertThat(response.statusCode()).isEqualTo(200);
    notCacheable(response);
    assertThat(response.headers().firstValue("Set-Cookie")).isEmpty();
    assertThat(targets.arrived).hasValue(1);
  }

  @Test
  @DisplayName("REQ-033: Later code of the request gets the session from the security context")
  void sessionInContext() throws Exception {
    assertThat(withHeader("GET", "/api/wer", logIn()).body()).isEqualTo(NAME);
    isProblem(withHeader("GET", "/api/wer", null), 401);
  }

  @Test
  @DisplayName("REQ-033: A request answered asynchronously also keeps its authentication")
  void asynchron() throws Exception {
    var response = withHeader("GET", "/api/spaeter", logIn());

    assertThat(response.statusCode()).isEqualTo(200);
    assertThat(response.body()).isEqualTo("da");
    notCacheable(response);
  }

  @Test
  @DisplayName("REQ-031: GET /bff/user delivers only the display name")
  void user() throws Exception {
    var response = withHeader("GET", "/bff/user", logIn());

    assertThat(response.statusCode()).isEqualTo(200);
    assertThat(response.body()).isEqualTo("{\"anzeigename\":\"" + NAME + "\"}");
    notCacheable(response);
  }

  @Test
  @DisplayName("REQ-031: An unknown id yields 401 without deleting a cookie newly set in the meantime")
  void unknownId() throws Exception {
    var response = withHeader("GET", "/bff/user", randomness());

    isProblem(response, 401);
    // A late 401 must not remove the cookie of a login completed in the meantime.
    assertThat(response.headers().allValues("Set-Cookie")).isEmpty();
  }

  @ParameterizedTest
  @ValueSource(strings = {"/api/bestellungen", "/bff/user"})
  @DisplayName("REQ-030: After the inactivity period a request yields 401 and ends the session, without Set-Cookie")
  void inactive(String path) throws Exception {
    var id = logIn();
    clock.ahead(Duration.ofMinutes(30));

    var response = withHeader("GET", path, id);

    isProblem(response, 401);
    assertThat(response.headers().allValues("Set-Cookie")).isEmpty();
    assertThat(store.read(id)).isEmpty();
  }

  @Test
  @DisplayName("REQ-030: After the maximum duration even a used session yields 401")
  void maxDuration() throws Exception {
    var id = logIn();
    for (var i = 0; i < 23; i++) {
      clock.ahead(Duration.ofMinutes(20));
      assertThat(withHeader("GET", "/bff/user", id).statusCode()).isEqualTo(200);
    }
    clock.ahead(Duration.ofMinutes(20));

    isProblem(withHeader("GET", "/bff/user", id), 401);
  }

  @Test
  @DisplayName("REQ-030: A rejected request without header does not count as activity")
  void rejectionIsNoActivity() throws Exception {
    var id = logIn();
    clock.ahead(Duration.ofMinutes(29));
    isProblem(send("GET", "/api/bestellungen", id), 403);
    clock.ahead(Duration.ofMinutes(1));

    isProblem(withHeader("GET", "/bff/user", id), 401);
  }

  // --- Exceptions and paths -----------------------------------------------------------------------------------------

  @ParameterizedTest
  @CsvSource({"/bff/login,503", "/bff/callback?code=x&state=y,400"})
  @DisplayName("REQ-033: Login and callback require neither session nor header")
  void loginAndCallbackExcluded(String path, int status) throws Exception {
    var response = send("GET", path, null);

    assertThat(response.statusCode()).isEqualTo(status);
    notCacheable(response);
    assertThat(response.headers().firstValue("Set-Cookie")).isEmpty();
  }

  @ParameterizedTest
  @ValueSource(strings = {"/bff/login/", "/bff/login/x", "/bff/callback/", "/bff/user/", "/api/bestellungen/",
      "/%61pi/bestellungen", "/API/bestellungen", "/Bff/user", "/bff/LOGIN"})
  @DisplayName("REQ-033: Altered paths lead to no target without a session")
  void alteredPaths(String path) throws Exception {
    assertThat(send("GET", path, null).statusCode()).isEqualTo(401);
    assertThat(withHeader("GET", path, null).statusCode()).isEqualTo(401);
    assertThat(targets.arrived).hasValue(0);
  }

  @Test
  @DisplayName("REQ-034: A path with an encoded letter requires the header as well")
  void encodedLetter() throws Exception {
    isProblem(send("GET", "/%61pi/bestellungen", logIn()), 403);
    assertThat(targets.arrived).hasValue(0);
  }

  @ParameterizedTest
  @ValueSource(strings = {"/api/%2e%2e/eigen", "/api/%2E%2E/eigen", "/api;x=1/bestellungen", "/api/bestellungen;x",
      "//api/bestellungen", "/api//bestellungen", "/api/%252e", "/api/./bestellungen", "/api/x/../bestellungen"})
  @DisplayName("REQ-033: Paths rejected by the firewall yield 404 and reach nothing")
  void firewall(String path, CapturedOutput log) throws Exception {
    for (var id : new String[] {null, logIn()}) {
      var response = withHeader("GET", path, id);

      isProblem(response, 404);
      notCacheable(response);
    }
    assertThat(targets.arrived).hasValue(0);
    assertThat(log.getOut()).contains("Rejected a request with an inadmissible path or header.");
  }

  @ParameterizedTest
  @ValueSource(strings = {"/api/a%2Fb", "/api/a%5Cb", "/api/%00"})
  @DisplayName("REQ-033: Some encoded paths are already rejected by the server with 400")
  void rejectedByServer(String path) throws Exception {
    assertThat(withHeader("GET", path, logIn()).statusCode()).isEqualTo(400);
    assertThat(targets.arrived).hasValue(0);
  }

  // --- Outside of the protected paths -------------------------------------------------------------------------------

  @Test
  @DisplayName("REQ-034: Without an own filter chain of the application all other paths are blocked")
  void remainingBlocked() throws Exception {
    var id = logIn();

    isProblem(send("GET", "/eigen", null), 401);
    isProblem(withHeader("GET", "/eigen", id), 401);
    isProblem(withHeader("GET", "/account", id), 401);
    // The CSRF protection of Spring stays in place there.
    isProblem(withHeader("POST", "/eigen", id), 403);
    assertThat(targets.arrived).hasValue(0);
  }

  // --- Responses and log --------------------------------------------------------------------------------------------

  @Test
  @DisplayName("NFR-015: The library enforces no-store even if the application sets something else")
  void applicationWantsCaching() throws Exception {
    var response = withHeader("GET", "/api/zwischenspeicherbar", logIn());

    assertThat(response.statusCode()).isEqualTo(200);
    assertThat(response.headers().allValues("Cache-Control")).containsExactly("no-store");
  }

  @Test
  @DisplayName("NFR-015: A response to an error in the target also carries no-store")
  void errorInTarget() throws Exception {
    var response = withHeader("GET", "/api/kaputt", logIn());

    assertThat(response.statusCode()).isEqualTo(500);
    notCacheable(response);
  }

  @Test
  @DisplayName("NFR-016: A rejected header produces exactly one log entry without values")
  void log(CapturedOutput log) throws Exception {
    var id = logIn();
    var wrong = randomness();

    send("GET", "/api/bestellungen?secret=" + wrong, id, "X-CSRF", wrong);
    withHeader("GET", "/bff/user", id);
    withHeader("GET", "/api/bestellungen;" + wrong, id);

    assertThat(log.getOut().split("Rejected a request without a valid X-CSRF header", -1)).hasSize(2);
    var everything = log.getOut() + log.getErr();
    assertThat(everything.contains(id)).isFalse();
    assertThat(everything.contains(wrong)).isFalse();
    assertThat(everything.contains(ACCESS) || everything.contains(REFRESH) || everything.contains(ID_TOKEN)).isFalse();
    // No password generated by Spring Boot.
    assertThat(everything).doesNotContain("generated security password");
  }
}
