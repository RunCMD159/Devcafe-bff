package de.devcafe.orderapi;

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

/** Own context: without keys ever loaded no token may be valid. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class KeysUnreachableTest {

  // A port that has just been released again: nobody answers there.
  static final String ISSUER = "http://127.0.0.1:" + freePort() + "/realms/devcafe";

  @LocalServerPort int port;

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    registry.add("order-api.issuer", () -> ISSUER);
  }

  @Test
  @DisplayName("REQ-037: If the keys are unreachable, there is no data and no internal details")
  void keysUnreachable() throws Exception {
    var claims = new JWTClaimsSet.Builder()
        .issuer(ISSUER)
        .audience("order-api")
        .expirationTime(Date.from(Instant.now().plusSeconds(60)))
        .build();
    var jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID("test").build(), claims);
    jwt.sign(new RSASSASigner(new RSAKeyGenerator(2048).generate()));
    var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/bestellungen"))
        .header("Authorization", "Bearer " + jwt.serialize())
        .build();

    var response = HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());

    // An error of the server, not of the token.
    assertThat(response.statusCode()).isEqualTo(500);
    assertThat(response.body()).doesNotContain("B-1001", "Exception", "certs", "realms", "Connection");
  }

  private static int freePort() {
    try (var socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
      return socket.getLocalPort();
    } catch (IOException e) {
      throw new IllegalStateException(e);
    }
  }
}
