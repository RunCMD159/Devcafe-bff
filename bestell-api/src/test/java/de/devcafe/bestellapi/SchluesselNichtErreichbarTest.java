package de.devcafe.bestellapi;

import static org.assertj.core.api.Assertions.assertThat;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.util.Date;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** Eigener Kontext: Ohne je geladene Schlüssel darf kein Token gelten. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class SchluesselNichtErreichbarTest {

  // Ein eben wieder freigegebener Port: Dort antwortet niemand.
  static final String ISSUER = "http://127.0.0.1:" + freierPort() + "/realms/devcafe";

  @LocalServerPort int port;

  @DynamicPropertySource
  static void einstellungen(DynamicPropertyRegistry registry) {
    registry.add("bestell-api.issuer", () -> ISSUER);
  }

  @Test
  @DisplayName("REQ-037: Sind die Schlüssel nicht erreichbar, gibt es keine Daten und keine internen Details")
  void schluesselNichtErreichbar() throws Exception {
    var claims = new JWTClaimsSet.Builder()
        .issuer(ISSUER)
        .audience("bestell-api")
        .expirationTime(Date.from(Instant.now().plusSeconds(60)))
        .build();
    var jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID("test").build(), claims);
    jwt.sign(new RSASSASigner(new RSAKeyGenerator(2048).generate()));
    var anfrage = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/bestellungen"))
        .header("Authorization", "Bearer " + jwt.serialize())
        .build();

    var antwort = HttpClient.newHttpClient().send(anfrage, HttpResponse.BodyHandlers.ofString());

    // Ein Fehler des Servers, nicht des Tokens.
    assertThat(antwort.statusCode()).isEqualTo(500);
    assertThat(antwort.body()).doesNotContain("B-1001", "Exception", "certs", "realms", "Connection");
  }

  private static int freierPort() {
    try (var socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
      return socket.getLocalPort();
    } catch (IOException e) {
      throw new IllegalStateException(e);
    }
  }
}
