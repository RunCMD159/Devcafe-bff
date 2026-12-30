package de.devcafe.bff;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/** Kleiner Identity Server aus JDK-Server und JOSE-Bibliothek: Token-Endpunkt mit PKCE-Prüfung und Schlüssel. */
final class TestIdentityServer {

  static final String CLIENT_SECRET = "test-geheimnis-" + UUID.randomUUID();

  final List<String> ausgegebeneTokens = new CopyOnWriteArrayList<>();
  final List<String> verifier = new CopyOnWriteArrayList<>();
  private final Map<String, String[]> codes = new ConcurrentHashMap<>();
  private final RSAKey schluessel;
  private final HttpServer server;

  TestIdentityServer() {
    try {
      schluessel = new RSAKeyGenerator(2048).keyID("test").generate();
      server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
    server.createContext("/realms/devcafe/protocol/openid-connect/certs",
        x -> antworte(x, 200, new JWKSet(schluessel.toPublicJWK()).toString()));
    server.createContext("/realms/devcafe/protocol/openid-connect/token", this::token);
    server.start();
  }

  String issuer() {
    return "http://127.0.0.1:" + server.getAddress().getPort() + "/realms/devcafe";
  }

  /** Spielt die Anmeldung: merkt sich Challenge und Nonce der Autorisierungsanfrage zu einem neuen Code. */
  String code(Map<String, String> anfrage) {
    var code = "code-" + UUID.randomUUID();
    codes.put(code, new String[] {anfrage.get("code_challenge"), anfrage.get("nonce")});
    return code;
  }

  void stoppe() {
    server.stop(0);
  }

  private void token(HttpExchange x) throws IOException {
    var formular = parameter(new String(x.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
    var erwartet = "Basic " + Base64.getEncoder()
        .encodeToString(("bestell-bff:" + CLIENT_SECRET).getBytes(StandardCharsets.UTF_8));
    var gemerkt = codes.remove(formular.getOrDefault("code", ""));
    var geprueft = formular.getOrDefault("code_verifier", "");
    if (!erwartet.equals(x.getRequestHeaders().getFirst("Authorization")) || gemerkt == null
        || !sha256(geprueft).equals(gemerkt[0])) {
      antworte(x, 400, "{\"error\":\"invalid_grant\"}");
      return;
    }
    verifier.add(geprueft);
    var access = jwt("bestell-api", null);
    var id = jwt("bestell-bff", gemerkt[1]);
    var refresh = "refresh-" + UUID.randomUUID();
    ausgegebeneTokens.addAll(List.of(access, id, refresh));
    antworte(x, 200, "{\"token_type\":\"Bearer\",\"expires_in\":60,\"scope\":\"openid profile basic\",\"access_token\":\""
        + access + "\",\"id_token\":\"" + id + "\",\"refresh_token\":\"" + refresh + "\"}");
  }

  private String jwt(String empfaenger, String nonce) {
    try {
      var claims = new JWTClaimsSet.Builder().issuer(issuer()).audience(empfaenger).subject("anna")
          .issueTime(new Date()).expirationTime(Date.from(Instant.now().plusSeconds(60))).jwtID(UUID.randomUUID().toString());
      if (nonce != null) {
        claims.claim("nonce", nonce);
      }
      var jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID("test").build(), claims.build());
      jwt.sign(new RSASSASigner(schluessel));
      return jwt.serialize();
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
  }

  static Map<String, String> parameter(String abfrage) {
    var ergebnis = new HashMap<String, String>();
    for (var paar : abfrage.split("&")) {
      var teile = paar.split("=", 2);
      ergebnis.put(URLDecoder.decode(teile[0], StandardCharsets.UTF_8),
          teile.length > 1 ? URLDecoder.decode(teile[1], StandardCharsets.UTF_8) : "");
    }
    return ergebnis;
  }

  private static String sha256(String text) {
    try {
      return Base64.getUrlEncoder().withoutPadding()
          .encodeToString(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.US_ASCII)));
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
  }

  static void antworte(HttpExchange x, int status, String json) throws IOException {
    var daten = json.getBytes(StandardCharsets.UTF_8);
    x.getResponseHeaders().set("Content-Type", "application/json");
    x.sendResponseHeaders(status, daten.length);
    x.getResponseBody().write(daten);
    x.close();
  }
}
