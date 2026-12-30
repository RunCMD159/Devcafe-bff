package de.devcafe.bestellapi;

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

  @Test
  @DisplayName("REQ-037: Ein unsigniertes Token (alg none) wird abgelehnt")
  void unsigniert() throws Exception {
    abgelehnt(hole(new PlainJWT(claims(c -> {})).serialize()));
  }

  @Test
  @DisplayName("REQ-037: Ein mit dem öffentlichen Schlüssel per HMAC signiertes Token wird abgelehnt")
  void hmacMitOeffentlichemSchluessel() throws Exception {
    var jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.HS256).keyID(SCHLUESSEL.getKeyID()).build(), claims(c -> {}));
    jwt.sign(new MACSigner(SCHLUESSEL.toRSAPublicKey().getEncoded()));
    abgelehnt(hole(jwt.serialize()));
  }

  @Test
  @DisplayName("REQ-037: Ein noch nicht gültiges Token (nbf) wird abgelehnt")
  void nochNichtGueltig() throws Exception {
    abgelehnt(hole(token(SCHLUESSEL, c -> c.notBeforeTime(Date.from(Instant.now().plusSeconds(30))))));
  }

  @Test
  @DisplayName("REQ-037: Ein Token mit unbekannter Schlüsselkennung wird abgelehnt")
  void unbekannteSchluesselkennung() throws Exception {
    var jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID("unbekannt").build(), claims(c -> {}));
    jwt.sign(new RSASSASigner(FREMDER_SCHLUESSEL));
    abgelehnt(hole(jwt.serialize()));
  }

  @Test
  @DisplayName("REQ-037: Nennt das Token neben der Bestell-API weitere Empfänger, gilt es")
  void mehrereEmpfaenger() throws Exception {
    assertThat(hole(token(SCHLUESSEL, c -> c.audience(List.of("bestell-bff", "bestell-api")))).statusCode()).isEqualTo(200);
  }

  @Test
  @DisplayName("REQ-037: Die Bereitschaft antwortet ohne Token")
  void bereitschaft() throws Exception {
    assertThat(sende("GET", "/intern/bereit", null).statusCode()).isEqualTo(204);
  }

  @Test
  @DisplayName("REQ-037: Alles außer den Bestellungen ist ohne Token mit 401 gesperrt")
  void gesperrtOhneToken() throws Exception {
    assertThat(abweichungen(null, 401)).isEmpty();
  }

  @Test
  @DisplayName("REQ-037: Alles außer den Bestellungen ist auch mit gültigem Token gesperrt (404)")
  void gesperrtMitToken() throws Exception {
    assertThat(abweichungen(token(SCHLUESSEL, c -> {}), 404)).isEmpty();
  }

  @Test
  @DisplayName("REQ-037: Mit ungültigem Token antwortet auch jeder gesperrte Pfad mit 401")
  void gesperrtMitUngueltigemToken() throws Exception {
    assertThat(abweichungen(token(FREMDER_SCHLUESSEL, c -> {}), 401)).isEmpty();
  }

  @Test
  @DisplayName("REQ-037: Ein gesperrter Pfad ergibt mit gültigem Token Problem Details ohne Zweifel am Token")
  void gesperrtAlsProblemDetails() throws Exception {
    var antwort = sende("GET", "/api/benutzer", token(SCHLUESSEL, c -> {}));
    assertThat(antwort.statusCode()).isEqualTo(404);
    assertThat(antwort.headers().firstValue("Content-Type")).hasValueSatisfying(t -> assertThat(t).startsWith("application/problem+json"));
    assertThat(antwort.headers().firstValue("WWW-Authenticate")).isEmpty();
    assertThat(antwort.body()).isEqualTo("{\"title\":\"Not Found\",\"status\":404}");
  }

  @Test
  @ExtendWith(OutputCaptureExtension.class)
  @DisplayName("REQ-037: Weder angenommene noch abgelehnte Tokens stehen im Log")
  void keinTokenImLog(CapturedOutput ausgabe) throws Exception {
    var tokens = List.of(
        token(SCHLUESSEL, c -> {}),
        token(FREMDER_SCHLUESSEL, c -> {}),
        token(SCHLUESSEL, c -> c.audience("bestell-bff")));
    for (var token : tokens) {
      hole(token);
      sende("GET", "/api/benutzer", token);
    }
    // Nur Wahrheitswerte prüfen: Eine Fehlermeldung darf das Token nicht selbst ausgeben.
    for (var token : tokens) {
      for (var teil : token.split("\\.")) {
        assertThat(ausgabe.getAll().contains(teil)).isFalse();
      }
    }
  }

  /** Fragt alle gesperrten Kombinationen an und meldet die, die anders als erwartet antworten. */
  private List<String> abweichungen(String token, int erwartet) throws IOException, InterruptedException {
    var anfragen = new ArrayList<>(List.of(
        "POST /api/bestellungen", "PUT /api/bestellungen", "DELETE /api/bestellungen", "PATCH /api/bestellungen",
        "HEAD /api/bestellungen", "OPTIONS /api/bestellungen", "POST /intern/bereit", "POST /logout"));
    for (var pfad : List.of("/", "/api", "/api/benutzer", "/api/bestellungen/", "/api/bestellungen/B-1001", "/intern",
        "/intern/bereit/x", "/actuator/health", "/error", "/login", "/logout", "/.well-known/oauth-protected-resource",
        "/.well-known/oauth-protected-resource/api/bestellungen")) {
      anfragen.add("GET " + pfad);
    }
    var abweichungen = new ArrayList<String>();
    for (var anfrage : anfragen) {
      var teile = anfrage.split(" ");
      var status = sende(teile[0], teile[1], token).statusCode();
      if (status != erwartet) {
        abweichungen.add(anfrage + " -> " + status);
      }
    }
    return abweichungen;
  }

  private static void abgelehnt(HttpResponse<String> antwort) {
    assertThat(antwort.statusCode()).isEqualTo(401);
    assertThat(antwort.body()).doesNotContain("B-1001");
  }

  private URI adresse() {
    return URI.create("http://127.0.0.1:" + port + "/api/bestellungen");
  }

  private HttpResponse<String> sende(String methode, String pfad, String token) throws IOException, InterruptedException {
    var anfrage = HttpRequest.newBuilder(adresse().resolve(pfad)).method(methode, HttpRequest.BodyPublishers.noBody());
    if (token != null) {
      anfrage.header("Authorization", "Bearer " + token);
    }
    return http.send(anfrage.build(), HttpResponse.BodyHandlers.ofString());
  }

  private HttpResponse<String> hole(String token) throws IOException, InterruptedException {
    var anfrage = HttpRequest.newBuilder(adresse());
    if (token != null) {
      anfrage.header("Authorization", "Bearer " + token);
    }
    return http.send(anfrage.build(), HttpResponse.BodyHandlers.ofString());
  }

  private static JWTClaimsSet claims(Consumer<JWTClaimsSet.Builder> aenderung) {
    var claims = new JWTClaimsSet.Builder()
        .issuer(ISSUER)
        .audience("bestell-api")
        .subject("anna")
        .issueTime(Date.from(Instant.now().minusSeconds(30)))
        .expirationTime(Date.from(Instant.now().plusSeconds(60)));
    aenderung.accept(claims);
    return claims.build();
  }

  private static String token(RSAKey schluessel, Consumer<JWTClaimsSet.Builder> aenderung) throws Exception {
    var jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(SCHLUESSEL.getKeyID()).build(), claims(aenderung));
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
