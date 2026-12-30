package de.devcafe.tokenhandler.konfiguration;

import java.net.URI;
import java.net.URISyntaxException;
import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Einstellungen unter {@code token-handler}; {@link #pruefe} bricht den Start bei fehlenden oder unsicheren Werten ab
 * (REQ-048).
 *
 * <p>Das Client-Secret gehört in eine Datei, nicht in Umgebung oder Konfiguration (NFR-012): Spring liest mit
 * {@code spring.config.import=configtree:/run/secrets/} jede Datei dort als Einstellung. Das Docker-Secret muss dafür
 * {@code token-handler.client-secret} heißen.
 *
 * @param issuer Adresse des Identity Servers, nur HTTPS
 * @param redirectUri öffentliche Adresse des Callbacks, endet auf {@code /bff/callback}
 * @param logoutRedirectUri Rückkehr nach dem Logout; ohne Angabe die Startseite neben dem Callback
 * @param geschuetztePfade Pfade, die Session und CSRF-Header verlangen; {@code /bff/user} und {@code /bff/logout} immer
 */
@ConfigurationProperties("token-handler")
public record TokenHandlerEinstellungen(String issuer, String clientId, String clientSecret, String redirectUri,
    String logoutRedirectUri, List<String> scopes, List<String> geschuetztePfade, Sitzungsgrenzen sitzung,
    Logingrenzen offeneLogins, Duration aufraeumIntervall) {

  private static final String CALLBACK = "/bff/callback";
  private static final Duration INAKTIVITAET = Duration.ofMinutes(30);
  private static final Duration HOECHSTDAUER = Duration.ofHours(8);
  private static final Duration LOGIN_GUELTIGKEIT = Duration.ofMinutes(10);
  private static final Duration AUFRAEUMEN_SPAETESTENS = Duration.ofMinutes(10);
  private static final int LOGINS_HOECHSTENS = 100_000;

  /** Grenzen der Session; sie lassen sich nur verkürzen (REQ-030). */
  public record Sitzungsgrenzen(Duration inaktivitaet, Duration hoechstdauer) {
    public Sitzungsgrenzen {
      inaktivitaet = inaktivitaet == null ? INAKTIVITAET : inaktivitaet;
      hoechstdauer = hoechstdauer == null ? HOECHSTDAUER : hoechstdauer;
    }
  }

  /** Grenzen für begonnene Logins (NFR-014). */
  public record Logingrenzen(Duration gueltigkeit, Integer hoechstzahl) {
    public Logingrenzen {
      gueltigkeit = gueltigkeit == null ? LOGIN_GUELTIGKEIT : gueltigkeit;
      hoechstzahl = hoechstzahl == null ? 1000 : hoechstzahl;
    }
  }

  public TokenHandlerEinstellungen {
    scopes = scopes == null ? List.of("openid", "profile") : List.copyOf(scopes);
    geschuetztePfade = geschuetztePfade == null ? List.of("/api/**") : List.copyOf(geschuetztePfade);
    sitzung = sitzung == null ? new Sitzungsgrenzen(null, null) : sitzung;
    offeneLogins = offeneLogins == null ? new Logingrenzen(null, null) : offeneLogins;
    aufraeumIntervall = aufraeumIntervall == null ? Duration.ofMinutes(1) : aufraeumIntervall;
  }

  @Override
  public String logoutRedirectUri() {
    // Der Callback endet auf /bff/callback; eine Ebene höher liegt die Startseite, auch unter einem Kontextpfad.
    return logoutRedirectUri != null ? logoutRedirectUri : URI.create(redirectUri).resolve("..").toString();
  }

  /**
   * Prüft alle Werte. Die Meldungen nennen nur die Einstellung, nie ihren Wert: Auch eine Adresse kann ein Passwort
   * enthalten.
   */
  void pruefe() {
    https("issuer", issuer);
    gesetzt("client-id", clientId);
    gesetzt("client-secret", clientSecret);
    // Nur HTTPS: Über den Callback kommt der Code, und __Host-Cookies gibt es nur dort.
    verlange(https("redirect-uri", redirectUri).getPath().endsWith(CALLBACK), "redirect-uri",
        "muss auf " + CALLBACK + " enden");
    if (logoutRedirectUri != null) {
      https("logout-redirect-uri", logoutRedirectUri);
    }
    verlange(scopes.contains("openid"), "scopes", "muss openid enthalten");
    // Eine leere Liste schaltete die Prüfung von Session und CSRF-Header für die API still ab.
    verlange(!geschuetztePfade.isEmpty() && geschuetztePfade.stream().allMatch(p -> p.startsWith("/")),
        "geschuetzte-pfade", "braucht mindestens einen Pfad, jeder beginnt mit /");
    hoechstens("sitzung.inaktivitaet", sitzung.inaktivitaet(), INAKTIVITAET);
    hoechstens("sitzung.hoechstdauer", sitzung.hoechstdauer(), HOECHSTDAUER);
    hoechstens("offene-logins.gueltigkeit", offeneLogins.gueltigkeit(), LOGIN_GUELTIGKEIT);
    hoechstens("aufraeum-intervall", aufraeumIntervall, AUFRAEUMEN_SPAETESTENS);
    verlange(offeneLogins.hoechstzahl() > 0 && offeneLogins.hoechstzahl() <= LOGINS_HOECHSTENS,
        "offene-logins.hoechstzahl", "muss zwischen 1 und " + LOGINS_HOECHSTENS + " liegen");
  }

  private static void gesetzt(String name, String wert) {
    verlange(wert != null && !wert.isBlank(), name, "fehlt");
  }

  private static URI https(String name, String wert) {
    gesetzt(name, wert);
    URI adresse;
    try {
      adresse = new URI(wert);
    } catch (URISyntaxException e) {
      // Ohne Ursache: Deren Meldung enthielte den Wert.
      throw fehler(name, "ist keine gültige Adresse");
    }
    verlange("https".equalsIgnoreCase(adresse.getScheme()) && adresse.getHost() != null
        && adresse.getRawUserInfo() == null && adresse.getRawQuery() == null && adresse.getRawFragment() == null,
        name, "muss eine https-Adresse ohne Benutzer, Parameter und Fragment sein");
    return adresse;
  }

  private static void hoechstens(String name, Duration wert, Duration grenze) {
    verlange(wert.isPositive() && wert.compareTo(grenze) <= 0, name,
        "muss größer als 0 und höchstens " + grenze.toMinutes() + " Minuten sein");
  }

  private static void verlange(boolean erfuellt, String name, String grund) {
    if (!erfuellt) {
      throw fehler(name, grund);
    }
  }

  private static IllegalStateException fehler(String name, String grund) {
    return new IllegalStateException("token-handler." + name + " " + grund + ".");
  }

  // Der Standard eines Records gäbe das Client-Secret aus.
  @Override
  public String toString() {
    return "TokenHandlerEinstellungen[clientSecret=***]";
  }
}
