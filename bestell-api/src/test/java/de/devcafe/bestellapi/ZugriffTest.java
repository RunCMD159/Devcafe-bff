package de.devcafe.bestellapi;

import static org.assertj.core.api.Assertions.assertThat;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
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
import java.util.Date;
import java.util.function.Consumer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** Die Bestell-API gegen einen kleinen Aussteller aus JDK-Server und JOSE-Bibliothek, ohne Keycloak. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ZugriffTest {

  static final RSAKey SCHLUESSEL = schluessel();
  static final RSAKey FREMDER_SCHLUESSEL = schluessel();
  static final HttpServer AUSSTELLER = aussteller();
  static final String ISSUER = "http://127.0.0.1:" + AUSSTELLER.getAddress().getPort() + "/realms/devcafe";

  @LocalServerPort int port;

  private final HttpClient http = HttpClient.newHttpClient();

  @DynamicPropertySource
  static void einstellungen(DynamicPropertyRegistry registry) {
    registry.add("bestell-api.issuer", () -> ISSUER);
  }

  @AfterAll
  static void stoppe() {
    AUSSTELLER.stop(0);
  }

  @Test
  @DisplayName("REQ-032: Ein gültiges Access Token liefert die Bestellungen")
  void gueltig() throws Exception {
    var antwort = hole(token(SCHLUESSEL, c -> {}));
    assertThat(antwort.statusCode()).isEqualTo(200);
    assertThat(antwort.body()).contains("\"nummer\"", "B-1001");
  }

  @Test
  @DisplayName("REQ-037: Ohne Token lautet die Antwort 401 als Problem Details")
  void ohneToken() throws Exception {
    var antwort = hole(null);
    abgelehnt(antwort);
    assertThat(antwort.headers().firstValue("Content-Type")).hasValueSatisfying(t -> assertThat(t).startsWith("application/problem+json"));
    assertThat(antwort.headers().firstValue("WWW-Authenticate")).hasValue("Bearer");
  }

  @Test
  @DisplayName("REQ-037: Ein seit 2 Sekunden abgelaufenes Token wird abgelehnt, ohne Toleranz")
  void abgelaufen() throws Exception {
    var antwort = hole(token(SCHLUESSEL, c -> c.expirationTime(Date.from(Instant.now().minusSeconds(2)))));
    abgelehnt(antwort);
    assertThat(antwort.body()).doesNotContainIgnoringCase("expired");
  }

  @Test
  @DisplayName("REQ-037: Ein Token ohne Ablaufzeit wird abgelehnt")
  void ohneAblauf() throws Exception {
    abgelehnt(hole(token(SCHLUESSEL, c -> c.expirationTime(null))));
  }

  @Test
  @DisplayName("REQ-037: Ein manipuliertes Token wird abgelehnt")
  void manipuliert() throws Exception {
    var teile = token(SCHLUESSEL, c -> {}).split("\\.");
    var inhalt = token(SCHLUESSEL, c -> c.subject("jemand-anderes")).split("\\.")[1];
    abgelehnt(hole(teile[0] + "." + inhalt + "." + teile[2]));
    abgelehnt(hole("kein.gueltiges.token"));
  }

  @Test
  @DisplayName("REQ-037: Ein mit fremdem Schlüssel signiertes Token wird abgelehnt")
  void fremderSchluessel() throws Exception {
    abgelehnt(hole(token(FREMDER_SCHLUESSEL, c -> {})));
  }

  @Test
  @DisplayName("REQ-037: Ein Token für einen anderen Empfänger wird abgelehnt")
  void andererEmpfaenger() throws Exception {
    abgelehnt(hole(token(SCHLUESSEL, c -> c.audience("bestell-bff"))));
    abgelehnt(hole(token(SCHLUESSEL, c -> c.claim("aud", null))));
  }

  @Test
  @DisplayName("REQ-037: Ein Token eines anderen Ausstellers wird abgelehnt")
  void andererAussteller() throws Exception {
    abgelehnt(hole(token(SCHLUESSEL, c -> c.issuer("https://boese.example/realms/devcafe"))));
  }

  @Test
  @DisplayName("REQ-037: Auch eine schreibende Anfrage ohne Token ergibt 401, nicht 403")
  void schreibendOhneToken() throws Exception {
    var anfrage = HttpRequest.newBuilder(adresse()).POST(HttpRequest.BodyPublishers.noBody()).build();
    assertThat(http.send(anfrage, HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(401);
  }

  private static void abgelehnt(HttpResponse<String> antwort) {
    assertThat(antwort.statusCode()).isEqualTo(401);
    assertThat(antwort.body()).doesNotContain("B-1001");
  }

  private URI adresse() {
    return URI.create("http://127.0.0.1:" + port + "/api/bestellungen");
  }

  private HttpResponse<String> hole(String token) throws IOException, InterruptedException {
    var anfrage = HttpRequest.newBuilder(adresse());
    if (token != null) {
      anfrage.header("Authorization", "Bearer " + token);
    }
    return http.send(anfrage.build(), HttpResponse.BodyHandlers.ofString());
  }

  private static String token(RSAKey schluessel, Consumer<JWTClaimsSet.Builder> aenderung) throws Exception {
    var claims = new JWTClaimsSet.Builder()
        .issuer(ISSUER)
        .audience("bestell-api")
        .subject("anna")
        .issueTime(Date.from(Instant.now().minusSeconds(30)))
        .expirationTime(Date.from(Instant.now().plusSeconds(60)));
    aenderung.accept(claims);
    var jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(SCHLUESSEL.getKeyID()).build(), claims.build());
    jwt.sign(new RSASSASigner(schluessel));
    return jwt.serialize();
  }

  private static RSAKey schluessel() {
    try {
      return new RSAKeyGenerator(2048).keyID("test").generate();
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
  }

  private static HttpServer aussteller() {
    try {
      var server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
      server.createContext("/realms/devcafe/protocol/openid-connect/certs", austausch -> {
        var daten = new JWKSet(SCHLUESSEL.toPublicJWK()).toString().getBytes(StandardCharsets.UTF_8);
        austausch.getResponseHeaders().set("Content-Type", "application/json");
        austausch.sendResponseHeaders(200, daten.length);
        austausch.getResponseBody().write(daten);
        austausch.close();
      });
      server.start();
      return server;
    } catch (IOException e) {
      throw new IllegalStateException(e);
    }
  }
}
