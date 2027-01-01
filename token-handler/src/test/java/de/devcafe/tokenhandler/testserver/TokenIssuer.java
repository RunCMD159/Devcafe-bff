package de.devcafe.tokenhandler.testserver;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

/** Codes and tokens of the test server. All accesses are synchronized on the object. */
final class TokenIssuer {

  private static final Duration CODE_LIFETIME = Duration.ofSeconds(60);
  private static final Duration REFRESH_LIFETIME = Duration.ofHours(10);
  /** Shape of the verifier according to RFC 7636. */
  private static final Pattern VERIFIER = Pattern.compile("[A-Za-z0-9._~-]{43,128}");

  private final Clock clock;
  private final RSAKey key;
  private final Map<String, Code> codes = new HashMap<>();
  private final Map<String, RefreshToken> refreshTokens = new HashMap<>();
  private final List<String> issued = new ArrayList<>();
  private Duration accessLifetime;
  private boolean rotation;
  private boolean singleSignOn;
  private LoginSetup latest;
  private String user;
  private String displayName;
  private String issuerInIdToken;
  private IdTokenFlaw idTokenFlaw;
  private boolean customExpiresIn;
  private Object expiresIn;
  private int number;

  TokenIssuer(Clock clock) {
    this.clock = clock;
    try {
      key = new RSAKeyGenerator(2048).keyID(UUID.randomUUID().toString()).generate();
    } catch (JOSEException e) {
      throw new IllegalStateException(e);
    }
    reset();
  }

  /** A login including all refresh tokens that originate from it. */
  private static final class LoginSetup {
    final String session = UUID.randomUUID().toString();
    final String user;
    final String displayName;
    final Instant instant;
    boolean ended;

    LoginSetup(String user, String displayName, Instant instant) {
      this.user = user;
      this.displayName = displayName;
      this.instant = instant;
    }
  }

  private static final class Code {
    final String challenge;
    final String nonce;
    final String redirectAddress;
    final LoginSetup authentication;
    final Instant expiry;
    boolean used;

    Code(String challenge, String nonce, String redirectAddress, LoginSetup authentication, Instant expiry) {
      this.challenge = challenge;
      this.nonce = nonce;
      this.redirectAddress = redirectAddress;
      this.authentication = authentication;
      this.expiry = expiry;
    }
  }

  private static final class RefreshToken {
    final LoginSetup authentication;
    final int number;
    final Instant expiry;
    boolean used;

    RefreshToken(LoginSetup authentication, int number, Instant expiry) {
      this.authentication = authentication;
      this.number = number;
      this.expiry = expiry;
    }
  }

  synchronized void reset() {
    codes.clear();
    refreshTokens.clear();
    issued.clear();
    accessLifetime = Duration.ofSeconds(60);
    rotation = true;
    singleSignOn = false;
    latest = null;
    user = "anna";
    displayName = "Anna Beispiel";
    issuerInIdToken = null;
    idTokenFlaw = null;
    customExpiresIn = false;
    expiresIn = null;
    number = 0;
  }

  synchronized void setExpiresIn(Object entry) {
    customExpiresIn = true;
    expiresIn = entry;
  }

  String keysAsJson() {
    return new JWKSet(key.toPublicJWK()).toString();
  }

  synchronized void setAccessTokenLifetime(Duration lifetime) {
    accessLifetime = lifetime;
  }

  synchronized void setIssuerInIdToken(String issuer) {
    issuerInIdToken = issuer;
  }

  synchronized void setIdTokenFlaw(IdTokenFlaw flaw) {
    idTokenFlaw = flaw;
  }

  synchronized void setRotation(boolean a) {
    rotation = a;
  }

  synchronized void setSingleSignOn(boolean on) {
    singleSignOn = on;
  }

  synchronized void setUser(String id, String name) {
    user = id;
    displayName = name;
  }

  synchronized String newCode(String challenge, String nonce, String redirectAddress) {
    var now = clock.instant();
    var code = TestIdentityServer.randomness();
    if (!singleSignOn || latest == null || latest.ended || !latest.user.equals(user)) {
      latest = new LoginSetup(user, displayName, now);
    }
    codes.put(code, new Code(challenge, nonce, redirectAddress, latest,
        now.plus(CODE_LIFETIME)));
    issued.add(code);
    return code;
  }

  /** @return the token response, or {@code null} for {@code invalid_grant} */
  synchronized Map<String, Object> redeemCode(String value, String redirectAddress, String verifier, String issuer,
      String clientId) {
    var code = codes.get(value);
    if (code == null) {
      return null;
    }
    if (code.used) {
      // RFC 6749 4.1.2: a second redemption indicates an intercepted code, therefore end everything.
      code.authentication.ended = true;
      return null;
    }
    // A failed attempt uses up the code as well, otherwise the verifier could be guessed.
    code.used = true;
    if (clock.instant().isAfter(code.expiry) || !code.redirectAddress.equals(redirectAddress)
        || !VERIFIER.matcher(verifier).matches() || !equal(sha256(verifier), code.challenge)) {
      return null;
    }
    return response(code.authentication, code.nonce, true, issuer, clientId);
  }

  /** @return the token response, or {@code null} for {@code invalid_grant} */
  synchronized Map<String, Object> refresh(String value, String issuer, String clientId) {
    var token = refreshTokens.get(value);
    if (token == null || token.authentication.ended || clock.instant().isAfter(token.expiry)) {
      return null;
    }
    if (token.used) {
      // Like Keycloak: whoever presents a used token ends the whole login.
      token.authentication.ended = true;
      return null;
    }
    token.used = rotation;
    return response(token.authentication, null, rotation, issuer, clientId);
  }

  synchronized void revoke(String value) {
    var token = refreshTokens.get(value);
    if (token != null) {
      token.authentication.ended = true;
    }
  }

  synchronized void discardRefreshTokens() {
    refreshTokens.values().forEach(t -> t.authentication.ended = true);
  }

  synchronized Integer numberOf(String value) {
    var token = refreshTokens.get(value);
    return token == null ? null : token.number;
  }

  synchronized int validRefreshTokens() {
    var now = clock.instant();
    return (int) refreshTokens.values().stream()
        .filter(t -> !t.used && !t.authentication.ended && !now.isAfter(t.expiry)).count();
  }

  synchronized List<String> issuedValues() {
    return List.copyOf(issued);
  }

  private Map<String, Object> response(LoginSetup authentication, String nonce, boolean withRefreshToken, String issuer,
      String clientId) {
    var response = new LinkedHashMap<String, Object>();
    response.put("token_type", "Bearer");
    var entry = customExpiresIn ? expiresIn : Long.valueOf(accessLifetime.toSeconds());
    if (entry != null) {
      response.put("expires_in", entry);
    }
    response.put("scope", "openid profile");
    var access = claims(authentication, issuer, "order-api").claim("azp", clientId).claim("scope", "openid profile");
    response.put("access_token", sign(access.build()));
    var id = claims(authentication, issuerInIdToken != null ? issuerInIdToken : issuer, clientId)
        .claim("azp", clientId)
        .claim("auth_time", Date.from(authentication.instant))
        .claim("name", authentication.displayName)
        .claim("preferred_username", authentication.user);
    // Only when redeeming the code: after a refresh there shall be no nonce in the ID token (OIDC Core 12.2).
    if (nonce != null) {
      id.claim("nonce", nonce);
    }
    response.put("id_token", signIdToken(id));
    issued.add((String) response.get("access_token"));
    issued.add((String) response.get("id_token"));
    if (withRefreshToken) {
      var refresh = TestIdentityServer.randomness();
      refreshTokens.put(refresh, new RefreshToken(authentication, ++number, clock.instant().plus(REFRESH_LIFETIME)));
      response.put("refresh_token", refresh);
      issued.add(refresh);
    }
    return response;
  }

  private JWTClaimsSet.Builder claims(LoginSetup authentication, String issuer, String audience) {
    var now = clock.instant();
    return new JWTClaimsSet.Builder()
        .issuer(issuer)
        .audience(audience)
        .subject(authentication.user)
        .issueTime(Date.from(now))
        .expirationTime(Date.from(now.plus(accessLifetime)))
        .jwtID(UUID.randomUUID().toString())
        .claim("sid", authentication.session);
  }

  private String signIdToken(JWTClaimsSet.Builder id) {
    if (idTokenFlaw == IdTokenFlaw.FOREIGN_AUDIENCE) {
      id.audience("another-client");
    } else if (idTokenFlaw == IdTokenFlaw.WRONG_NONCE) {
      id.claim("nonce", TestIdentityServer.randomness());
    } else if (idTokenFlaw == IdTokenFlaw.EXPIRED) {
      var now = clock.instant();
      id.issueTime(Date.from(now.minus(Duration.ofMinutes(10))))
          .expirationTime(Date.from(now.minus(Duration.ofMinutes(5))));
    }
    if (idTokenFlaw != IdTokenFlaw.FOREIGN_KEY) {
      return sign(id.build());
    }
    try {
      // Same key id: the client picks the published key, and only the signature check can tell.
      var foreign = new RSAKeyGenerator(2048).keyID(key.getKeyID()).generate();
      return sign(id.build(), foreign);
    } catch (JOSEException e) {
      throw new IllegalStateException(e);
    }
  }

  private String sign(JWTClaimsSet claims) {
    return sign(claims, key);
  }

  private static String sign(JWTClaimsSet claims, RSAKey key) {
    try {
      var jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(key.getKeyID()).build(),
          claims);
      jwt.sign(new RSASSASigner(key));
      return jwt.serialize();
    } catch (JOSEException e) {
      throw new IllegalStateException(e);
    }
  }

  private static boolean equal(String one, String two) {
    return MessageDigest.isEqual(one.getBytes(StandardCharsets.UTF_8), two.getBytes(StandardCharsets.UTF_8));
  }

  private static String sha256(String text) {
    try {
      return Base64.getUrlEncoder().withoutPadding()
          .encodeToString(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.US_ASCII)));
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }
}
