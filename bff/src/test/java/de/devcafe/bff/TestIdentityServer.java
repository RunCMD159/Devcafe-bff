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

/** Small identity server made of the JDK server and a JOSE library: token endpoint with PKCE check and keys. */
final class TestIdentityServer {

  static final String CLIENT_SECRET = "test-secret-" + UUID.randomUUID();

  final List<String> issuedTokens = new CopyOnWriteArrayList<>();
  final List<String> verifier = new CopyOnWriteArrayList<>();
  private final Map<String, String[]> codes = new ConcurrentHashMap<>();
  private final RSAKey key;
  private final HttpServer server;

  TestIdentityServer() {
    try {
      key = new RSAKeyGenerator(2048).keyID("test").generate();
      server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
    server.createContext("/realms/devcafe/protocol/openid-connect/certs",
        x -> respond(x, 200, new JWKSet(key.toPublicJWK()).toString()));
    server.createContext("/realms/devcafe/protocol/openid-connect/token", this::token);
    server.start();
  }

  String issuer() {
    return "http://127.0.0.1:" + server.getAddress().getPort() + "/realms/devcafe";
  }

  /** Plays the login: remembers challenge and nonce of the authorization request for a new code. */
  String code(Map<String, String> request) {
    var code = "code-" + UUID.randomUUID();
    codes.put(code, new String[] {request.get("code_challenge"), request.get("nonce")});
    return code;
  }

  void stop() {
    server.stop(0);
  }

  private void token(HttpExchange x) throws IOException {
    var form = parameter(new String(x.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
    var expected = "Basic " + Base64.getEncoder()
        .encodeToString(("bestell-bff:" + CLIENT_SECRET).getBytes(StandardCharsets.UTF_8));
    var remembered = codes.remove(form.getOrDefault("code", ""));
    var checked = form.getOrDefault("code_verifier", "");
    if (!expected.equals(x.getRequestHeaders().getFirst("Authorization")) || remembered == null
        || !sha256(checked).equals(remembered[0])) {
      respond(x, 400, "{\"error\":\"invalid_grant\"}");
      return;
    }
    verifier.add(checked);
    var access = jwt("order-api", null);
    var id = jwt("bestell-bff", remembered[1]);
    var refresh = "refresh-" + UUID.randomUUID();
    issuedTokens.addAll(List.of(access, id, refresh));
    respond(x, 200, "{\"token_type\":\"Bearer\",\"expires_in\":60,\"scope\":\"openid profile basic\",\"access_token\":\""
        + access + "\",\"id_token\":\"" + id + "\",\"refresh_token\":\"" + refresh + "\"}");
  }

  private String jwt(String audience, String nonce) {
    try {
      var claims = new JWTClaimsSet.Builder().issuer(issuer()).audience(audience).subject("anna")
          .issueTime(new Date()).expirationTime(Date.from(Instant.now().plusSeconds(60))).jwtID(UUID.randomUUID().toString());
      if (nonce != null) {
        claims.claim("nonce", nonce);
      }
      var jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID("test").build(), claims.build());
      jwt.sign(new RSASSASigner(key));
      return jwt.serialize();
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
  }

  static Map<String, String> parameter(String query) {
    var result = new HashMap<String, String>();
    for (var pair : query.split("&")) {
      var parts = pair.split("=", 2);
      result.put(URLDecoder.decode(parts[0], StandardCharsets.UTF_8),
          parts.length > 1 ? URLDecoder.decode(parts[1], StandardCharsets.UTF_8) : "");
    }
    return result;
  }

  private static String sha256(String text) {
    try {
      return Base64.getUrlEncoder().withoutPadding()
          .encodeToString(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.US_ASCII)));
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
  }

  static void respond(HttpExchange x, int status, String json) throws IOException {
    var data = json.getBytes(StandardCharsets.UTF_8);
    x.getResponseHeaders().set("Content-Type", "application/json");
    x.sendResponseHeaders(status, data.length);
    x.getResponseBody().write(data);
    x.close();
  }
}
