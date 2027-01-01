package de.devcafe.orderapi;

import static org.assertj.core.api.Assertions.assertThat;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.PlainJWT;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.function.Consumer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** The order API against a small issuer made of the JDK server and a JOSE library, without Keycloak. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class AccessTest {

  static final RSAKey KEY = key();
  static final RSAKey FOREIGN_KEY = key();
  static final HttpServer ISSUER_ID = issuer();
  static final String ISSUER = "http://127.0.0.1:" + ISSUER_ID.getAddress().getPort() + "/realms/devcafe";

  @LocalServerPort int port;

  private final HttpClient http = HttpClient.newHttpClient();

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    registry.add("order-api.issuer", () -> ISSUER);
  }

  @AfterAll
  static void stop() {
    ISSUER_ID.stop(0);
  }

  @Test
  @DisplayName("REQ-032: A valid access token delivers the orders")
  void valid() throws Exception {
    var response = fetch(token(KEY, c -> {}));
    assertThat(response.statusCode()).isEqualTo(200);
    assertThat(response.body()).contains("\"nummer\"", "B-1001");
  }

  @Test
  @DisplayName("REQ-037: Without a token the response is 401 as problem details")
  void withoutToken() throws Exception {
    var response = fetch(null);
    rejected(response);
    assertThat(response.headers().firstValue("Content-Type")).hasValueSatisfying(t -> assertThat(t).startsWith("application/problem+json"));
    assertThat(response.headers().firstValue("WWW-Authenticate")).hasValue("Bearer");
  }

  @Test
  @DisplayName("REQ-037: A token expired 2 seconds ago is rejected, without tolerance")
  void expired() throws Exception {
    var response = fetch(token(KEY, c -> c.expirationTime(Date.from(Instant.now().minusSeconds(2)))));
    rejected(response);
    assertThat(response.body()).doesNotContainIgnoringCase("expired");
  }

  @Test
  @DisplayName("REQ-037: A token without expiry time is rejected")
  void withoutExpiry() throws Exception {
    rejected(fetch(token(KEY, c -> c.expirationTime(null))));
  }

  @Test
  @DisplayName("REQ-037: A tampered token is rejected")
  void tamperedToken() throws Exception {
    var parts = token(KEY, c -> {}).split("\\.");
    var content = token(KEY, c -> c.subject("somebody-else")).split("\\.")[1];
    rejected(fetch(parts[0] + "." + content + "." + parts[2]));
    rejected(fetch("not.a.valid.token"));
  }

  @Test
  @DisplayName("REQ-037: A token signed with a foreign key is rejected")
  void foreignKey() throws Exception {
    rejected(fetch(token(FOREIGN_KEY, c -> {})));
  }

  @Test
  @DisplayName("REQ-037: A token for another audience is rejected")
  void otherAudience() throws Exception {
    rejected(fetch(token(KEY, c -> c.audience("bestell-bff"))));
    rejected(fetch(token(KEY, c -> c.claim("aud", null))));
  }

  @Test
  @DisplayName("REQ-037: A token of another issuer is rejected")
  void otherIssuer() throws Exception {
    rejected(fetch(token(KEY, c -> c.issuer("https://boese.example/realms/devcafe"))));
  }

  @Test
  @DisplayName("REQ-037: A writing request without a token also yields 401, not 403")
  void writingWithoutToken() throws Exception {
    var request = HttpRequest.newBuilder(address()).POST(HttpRequest.BodyPublishers.noBody()).build();
    assertThat(http.send(request, HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(401);
  }

  @Test
  @DisplayName("REQ-037: An unsigned token (alg none) is rejected")
  void unsigned() throws Exception {
    rejected(fetch(new PlainJWT(claims(c -> {})).serialize()));
  }

  @Test
  @DisplayName("REQ-037: A token signed with the public key via HMAC is rejected")
  void hmacWithPublicKey() throws Exception {
    var jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.HS256).keyID(KEY.getKeyID()).build(), claims(c -> {}));
    jwt.sign(new MACSigner(KEY.toRSAPublicKey().getEncoded()));
    rejected(fetch(jwt.serialize()));
  }

  @Test
  @DisplayName("REQ-037: A token that is not yet valid (nbf) is rejected")
  void notYetValid() throws Exception {
    rejected(fetch(token(KEY, c -> c.notBeforeTime(Date.from(Instant.now().plusSeconds(30))))));
  }

  @Test
  @DisplayName("REQ-037: A token with an unknown key id is rejected")
  void unknownKeyId() throws Exception {
    var jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID("unknown").build(), claims(c -> {}));
    jwt.sign(new RSASSASigner(FOREIGN_KEY));
    rejected(fetch(jwt.serialize()));
  }

  @Test
  @DisplayName("REQ-037: If the token names further audiences besides the order API, it is valid")
  void multipleAudiences() throws Exception {
    assertThat(fetch(token(KEY, c -> c.audience(List.of("bestell-bff", "order-api")))).statusCode()).isEqualTo(200);
  }

  @Test
  @DisplayName("REQ-037: The readiness answers without a token")
  void readiness() throws Exception {
    assertThat(send("GET", "/internal/ready", null).statusCode()).isEqualTo(204);
  }

  @Test
  @DisplayName("REQ-037: Everything except the orders is blocked with 401 without a token")
  void blockedWithoutToken() throws Exception {
    assertThat(deviations(null, 401)).isEmpty();
  }

  @Test
  @DisplayName("REQ-037: Everything except the orders is blocked even with a valid token (404)")
  void blockedWithToken() throws Exception {
    assertThat(deviations(token(KEY, c -> {}), 404)).isEmpty();
  }

  @Test
  @DisplayName("REQ-037: With an invalid token every blocked path also answers with 401")
  void blockedWithInvalidToken() throws Exception {
    assertThat(deviations(token(FOREIGN_KEY, c -> {}), 401)).isEmpty();
  }

  @Test
  @DisplayName("REQ-037: A blocked path yields problem details with a valid token, without casting doubt on the token")
  void blockedAsProblemDetails() throws Exception {
    var response = send("GET", "/api/benutzer", token(KEY, c -> {}));
    assertThat(response.statusCode()).isEqualTo(404);
    assertThat(response.headers().firstValue("Content-Type")).hasValueSatisfying(t -> assertThat(t).startsWith("application/problem+json"));
    assertThat(response.headers().firstValue("WWW-Authenticate")).isEmpty();
    assertThat(response.body()).isEqualTo("{\"title\":\"Not Found\",\"status\":404}");
  }

  @Test
  @ExtendWith(OutputCaptureExtension.class)
  @DisplayName("REQ-037: Neither accepted nor rejected tokens appear in the log")
  void noTokenInLog(CapturedOutput output) throws Exception {
    var tokens = List.of(
        token(KEY, c -> {}),
        token(FOREIGN_KEY, c -> {}),
        token(KEY, c -> c.audience("bestell-bff")));
    for (var token : tokens) {
      fetch(token);
      send("GET", "/api/benutzer", token);
    }
    // Check boolean values only: an error message must not print the token itself.
    for (var token : tokens) {
      for (var part : token.split("\\.")) {
        assertThat(output.getAll().contains(part)).isFalse();
      }
    }
  }

  /** Requests all blocked combinations and reports those that answer differently than expected. */
  private List<String> deviations(String token, int expected) throws IOException, InterruptedException {
    var requests = new ArrayList<>(List.of(
        "POST /api/bestellungen", "PUT /api/bestellungen", "DELETE /api/bestellungen", "PATCH /api/bestellungen",
        "HEAD /api/bestellungen", "OPTIONS /api/bestellungen", "POST /internal/ready", "POST /logout"));
    for (var path : List.of("/", "/api", "/api/benutzer", "/api/bestellungen/", "/api/bestellungen/B-1001", "/intern",
        "/internal/ready/x", "/actuator/health", "/error", "/login", "/logout", "/.well-known/oauth-protected-resource",
        "/.well-known/oauth-protected-resource/api/bestellungen")) {
      requests.add("GET " + path);
    }
    var deviations = new ArrayList<String>();
    for (var request : requests) {
      var parts = request.split(" ");
      var status = send(parts[0], parts[1], token).statusCode();
      if (status != expected) {
        deviations.add(request + " -> " + status);
      }
    }
    return deviations;
  }

  private static void rejected(HttpResponse<String> response) {
    assertThat(response.statusCode()).isEqualTo(401);
    assertThat(response.body()).doesNotContain("B-1001");
  }

  private URI address() {
    return URI.create("http://127.0.0.1:" + port + "/api/bestellungen");
  }

  private HttpResponse<String> send(String methode, String path, String token) throws IOException, InterruptedException {
    var request = HttpRequest.newBuilder(address().resolve(path)).method(methode, HttpRequest.BodyPublishers.noBody());
    if (token != null) {
      request.header("Authorization", "Bearer " + token);
    }
    return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
  }

  private HttpResponse<String> fetch(String token) throws IOException, InterruptedException {
    var request = HttpRequest.newBuilder(address());
    if (token != null) {
      request.header("Authorization", "Bearer " + token);
    }
    return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
  }

  private static JWTClaimsSet claims(Consumer<JWTClaimsSet.Builder> change) {
    var claims = new JWTClaimsSet.Builder()
        .issuer(ISSUER)
        .audience("order-api")
        .subject("anna")
        .issueTime(Date.from(Instant.now().minusSeconds(30)))
        .expirationTime(Date.from(Instant.now().plusSeconds(60)));
    change.accept(claims);
    return claims.build();
  }

  private static String token(RSAKey key, Consumer<JWTClaimsSet.Builder> change) throws Exception {
    var jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(KEY.getKeyID()).build(), claims(change));
    jwt.sign(new RSASSASigner(key));
    return jwt.serialize();
  }

  private static RSAKey key() {
    try {
      return new RSAKeyGenerator(2048).keyID("test").generate();
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
  }

  private static HttpServer issuer() {
    try {
      var server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
      server.createContext("/realms/devcafe/protocol/openid-connect/certs", exchange -> {
        var data = new JWKSet(KEY.toPublicJWK()).toString().getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(200, data.length);
        exchange.getResponseBody().write(data);
        exchange.close();
      });
      server.start();
      return server;
    } catch (IOException e) {
      throw new IllegalStateException(e);
    }
  }
}
