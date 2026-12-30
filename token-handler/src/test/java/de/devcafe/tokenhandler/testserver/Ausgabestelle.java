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

/** Codes und Tokens des Test-Servers. Alle Zugriffe sind über das Objekt synchronisiert. */
final class Ausgabestelle {

  private static final Duration CODE_LAUFZEIT = Duration.ofSeconds(60);
  private static final Duration REFRESH_LAUFZEIT = Duration.ofHours(10);
  /** Form des Verifiers nach RFC 7636. */
  private static final Pattern VERIFIER = Pattern.compile("[A-Za-z0-9._~-]{43,128}");

  private final Clock uhr;
  private final RSAKey schluessel;
  private final Map<String, Code> codes = new HashMap<>();
  private final Map<String, RefreshToken> refreshTokens = new HashMap<>();
  private final List<String> ausgegeben = new ArrayList<>();
  private Duration accessLaufzeit;
  private boolean rotation;
  private String benutzer;
  private String anzeigename;
  private String ausstellerImIdToken;
  private boolean eigenesExpiresIn;
  private Object expiresIn;
  private int nummer;

  Ausgabestelle(Clock uhr) {
    this.uhr = uhr;
    try {
      schluessel = new RSAKeyGenerator(2048).keyID(UUID.randomUUID().toString()).generate();
    } catch (JOSEException e) {
      throw new IllegalStateException(e);
    }
    zuruecksetzen();
  }

  /** Eine Anmeldung samt aller daraus entstandenen Refresh Tokens. */
  private static final class Anmeldung {
    final String sitzung = UUID.randomUUID().toString();
    final String benutzer;
    final String anzeigename;
    final Instant zeitpunkt;
    boolean beendet;

    Anmeldung(String benutzer, String anzeigename, Instant zeitpunkt) {
      this.benutzer = benutzer;
      this.anzeigename = anzeigename;
      this.zeitpunkt = zeitpunkt;
    }
  }

  private static final class Code {
    final String challenge;
    final String nonce;
    final String rueckadresse;
    final Anmeldung anmeldung;
    final Instant ablauf;
    boolean benutzt;

    Code(String challenge, String nonce, String rueckadresse, Anmeldung anmeldung, Instant ablauf) {
      this.challenge = challenge;
      this.nonce = nonce;
      this.rueckadresse = rueckadresse;
      this.anmeldung = anmeldung;
      this.ablauf = ablauf;
    }
  }

  private static final class RefreshToken {
    final Anmeldung anmeldung;
    final int nummer;
    final Instant ablauf;
    boolean benutzt;

    RefreshToken(Anmeldung anmeldung, int nummer, Instant ablauf) {
      this.anmeldung = anmeldung;
      this.nummer = nummer;
      this.ablauf = ablauf;
    }
  }

  synchronized void zuruecksetzen() {
    codes.clear();
    refreshTokens.clear();
    ausgegeben.clear();
    accessLaufzeit = Duration.ofSeconds(60);
    rotation = true;
    benutzer = "anna";
    anzeigename = "Anna Beispiel";
    ausstellerImIdToken = null;
    eigenesExpiresIn = false;
    expiresIn = null;
    nummer = 0;
  }

  synchronized void setzeExpiresIn(Object angabe) {
    eigenesExpiresIn = true;
    expiresIn = angabe;
  }

  String schluesselAlsJson() {
    return new JWKSet(schluessel.toPublicJWK()).toString();
  }

  synchronized void setzeAccessTokenLaufzeit(Duration laufzeit) {
    accessLaufzeit = laufzeit;
  }

  synchronized void setzeAusstellerImIdToken(String aussteller) {
    ausstellerImIdToken = aussteller;
  }

  synchronized void setzeRotation(boolean ein) {
    rotation = ein;
  }

  synchronized void setzeBenutzer(String kennung, String name) {
    benutzer = kennung;
    anzeigename = name;
  }

  synchronized String neuerCode(String challenge, String nonce, String rueckadresse) {
    var jetzt = uhr.instant();
    var code = TestIdentityServer.zufall();
    codes.put(code, new Code(challenge, nonce, rueckadresse, new Anmeldung(benutzer, anzeigename, jetzt),
        jetzt.plus(CODE_LAUFZEIT)));
    ausgegeben.add(code);
    return code;
  }

  /** @return die Token-Antwort oder {@code null} für {@code invalid_grant} */
  synchronized Map<String, Object> loeseCodeEin(String wert, String rueckadresse, String verifier, String issuer,
      String clientId) {
    var code = codes.get(wert);
    if (code == null) {
      return null;
    }
    if (code.benutzt) {
      // RFC 6749 4.1.2: Ein zweites Einlösen deutet auf einen abgefangenen Code hin, daher alles beenden.
      code.anmeldung.beendet = true;
      return null;
    }
    // Auch ein gescheiterter Versuch verbraucht den Code, sonst ließe sich der Verifier erraten.
    code.benutzt = true;
    if (uhr.instant().isAfter(code.ablauf) || !code.rueckadresse.equals(rueckadresse)
        || !VERIFIER.matcher(verifier).matches() || !gleich(sha256(verifier), code.challenge)) {
      return null;
    }
    return antwort(code.anmeldung, code.nonce, true, issuer, clientId);
  }

  /** @return die Token-Antwort oder {@code null} für {@code invalid_grant} */
  synchronized Map<String, Object> erneuere(String wert, String issuer, String clientId) {
    var token = refreshTokens.get(wert);
    if (token == null || token.anmeldung.beendet || uhr.instant().isAfter(token.ablauf)) {
      return null;
    }
    if (token.benutzt) {
      // Wie Keycloak: Wer ein verbrauchtes Token vorlegt, beendet die ganze Anmeldung.
      token.anmeldung.beendet = true;
      return null;
    }
    token.benutzt = rotation;
    return antwort(token.anmeldung, null, rotation, issuer, clientId);
  }

  synchronized void widerrufe(String wert) {
    var token = refreshTokens.get(wert);
    if (token != null) {
      token.anmeldung.beendet = true;
    }
  }

  synchronized void verwerfeRefreshTokens() {
    refreshTokens.values().forEach(t -> t.anmeldung.beendet = true);
  }

  synchronized Integer nummerVon(String wert) {
    var token = refreshTokens.get(wert);
    return token == null ? null : token.nummer;
  }

  synchronized int gueltigeRefreshTokens() {
    var jetzt = uhr.instant();
    return (int) refreshTokens.values().stream()
        .filter(t -> !t.benutzt && !t.anmeldung.beendet && !jetzt.isAfter(t.ablauf)).count();
  }

  synchronized List<String> ausgegebeneWerte() {
    return List.copyOf(ausgegeben);
  }

  private Map<String, Object> antwort(Anmeldung anmeldung, String nonce, boolean mitRefreshToken, String issuer,
      String clientId) {
    var antwort = new LinkedHashMap<String, Object>();
    antwort.put("token_type", "Bearer");
    var angabe = eigenesExpiresIn ? expiresIn : Long.valueOf(accessLaufzeit.toSeconds());
    if (angabe != null) {
      antwort.put("expires_in", angabe);
    }
    antwort.put("scope", "openid profile");
    var access = ansprueche(anmeldung, issuer, "bestell-api").claim("azp", clientId).claim("scope", "openid profile");
    antwort.put("access_token", signiere(access.build()));
    var id = ansprueche(anmeldung, ausstellerImIdToken != null ? ausstellerImIdToken : issuer, clientId)
        .claim("azp", clientId)
        .claim("auth_time", Date.from(anmeldung.zeitpunkt))
        .claim("name", anmeldung.anzeigename)
        .claim("preferred_username", anmeldung.benutzer);
    // Nur beim Einlösen des Codes: Nach einem Refresh soll keine Nonce im ID Token stehen (OIDC Core 12.2).
    if (nonce != null) {
      id.claim("nonce", nonce);
    }
    antwort.put("id_token", signiere(id.build()));
    ausgegeben.add((String) antwort.get("access_token"));
    ausgegeben.add((String) antwort.get("id_token"));
    if (mitRefreshToken) {
      var refresh = TestIdentityServer.zufall();
      refreshTokens.put(refresh, new RefreshToken(anmeldung, ++nummer, uhr.instant().plus(REFRESH_LAUFZEIT)));
      antwort.put("refresh_token", refresh);
      ausgegeben.add(refresh);
    }
    return antwort;
  }

  private JWTClaimsSet.Builder ansprueche(Anmeldung anmeldung, String issuer, String empfaenger) {
    var jetzt = uhr.instant();
    return new JWTClaimsSet.Builder()
        .issuer(issuer)
        .audience(empfaenger)
        .subject(anmeldung.benutzer)
        .issueTime(Date.from(jetzt))
        .expirationTime(Date.from(jetzt.plus(accessLaufzeit)))
        .jwtID(UUID.randomUUID().toString())
        .claim("sid", anmeldung.sitzung);
  }

  private String signiere(JWTClaimsSet ansprueche) {
    try {
      var jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(schluessel.getKeyID()).build(),
          ansprueche);
      jwt.sign(new RSASSASigner(schluessel));
      return jwt.serialize();
    } catch (JOSEException e) {
      throw new IllegalStateException(e);
    }
  }

  private static boolean gleich(String eins, String zwei) {
    return MessageDigest.isEqual(eins.getBytes(StandardCharsets.UTF_8), zwei.getBytes(StandardCharsets.UTF_8));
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
