package de.devcafe.tokenhandler.testserver;

import com.nimbusds.jose.util.JSONObjectUtils;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.ReadWriteLock;
import java.util.concurrent.locks.ReentrantReadWriteLock;

/**
 * <strong>Nur für Tests.</strong> Kleiner Identity Server über HTTPS mit steuerbaren Fehlern, als Ersatz für Keycloak in
 * Java-Tests (ADR 0004). Er meldet ohne Passwort an, hält alles im Speicher und darf nie außerhalb von Tests laufen. Er
 * lauscht nur auf {@code 127.0.0.1}.
 *
 * <pre>{@code
 * try (var idp = TestIdentityServer.starte()) {
 *   idp.erlaubeRueckadresse("https://app.example.com/bff/callback");
 *   URI rueckleitung = idp.anmelden(autorisierungsAnfrage); // enthält code und state
 *   var halt = idp.halteAn(Endpunkt.TOKEN);                 // Refresh offen halten
 *   halt.warteAufAnfragen(1, Duration.ofSeconds(5));
 *   halt.gibFrei();
 *   idp.refreshAufrufe();
 * }
 * }</pre>
 *
 * <p>Clients vertrauen dem Zertifikat über {@link #vertrauen}. Die Klasse braucht weder JUnit noch Spring und trägt keine
 * Spring-Annotationen, damit kein Component-Scan sie aufgreift.
 */
public final class TestIdentityServer implements AutoCloseable {

  private static final String REALM = "/realms/devcafe";
  private static final String CLIENT_ID = "bestell-bff";
  private static final String DEMO_RUECKADRESSE = "https://app.example.com/bff/callback";

  private static final List<String> VERFAHREN = List.of("client_secret_basic", "client_secret_post");

  private volatile List<String> nachweisverfahren = VERFAHREN;
  private final String clientGeheimnis = zufall();
  private final Ausgabestelle ausgabe;
  private final TestZertifikat zertifikat = TestZertifikat.desTestlaufs();
  private final Path ordner;
  private final Vertrauen vertrauen;
  private final int port;

  private final Set<String> rueckadressen = ConcurrentHashMap.newKeySet();
  private final Map<Endpunkt, Stoerung> stoerungen = new ConcurrentHashMap<>();
  private final Map<Endpunkt, Haltepunkt> haltepunkte = new ConcurrentHashMap<>();
  private final Map<Endpunkt, AtomicInteger> aufrufe = new EnumMap<>(Endpunkt.class);
  private final AtomicInteger codeEinloesungen = new AtomicInteger();
  private final AtomicInteger refreshAufrufe = new AtomicInteger();
  private final List<Aufruf> protokoll = new CopyOnWriteArrayList<>();
  private final List<Thread> threads = new CopyOnWriteArrayList<>();

  /** Nur für den Test des Zurücksetzens: läuft in der Anfrage direkt vor dem Eintrag ins Protokoll. */
  volatile Runnable vorDemProtokollieren = () -> {};

  /** Anfragen halten die Lesesperre, das Zurücksetzen die Schreibsperre: Es wartet so auf alle laufenden. */
  private final ReadWriteLock laufend = new ReentrantReadWriteLock();

  private HttpsServer server;
  private ExecutorService ausfuehrer;
  private boolean geschlossen;

  private TestIdentityServer(Clock uhr) {
    ausgabe = new Ausgabestelle(uhr);
    for (var endpunkt : Endpunkt.values()) {
      aufrufe.put(endpunkt, new AtomicInteger());
    }
    rueckadressen.add(DEMO_RUECKADRESSE);
    try {
      ordner = Files.createTempDirectory("test-identity-server");
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
    vertrauen = new Vertrauen(zertifikat.zertifikat(), ordner.resolve("truststore.p12"), zufall());
    port = oeffne(0);
  }

  public static TestIdentityServer starte() {
    return starte(Clock.systemUTC());
  }

  /** Die Uhr bestimmt Ausstellung und Ablauf von Codes und Tokens, nicht die Gültigkeit des Zertifikats. */
  public static TestIdentityServer starte(Clock uhr) {
    return new TestIdentityServer(uhr);
  }

  // --- Adressen und Zugangsdaten ------------------------------------------------------------------------------------

  public String issuer() {
    return "https://127.0.0.1:" + port + REALM;
  }

  public URI discoveryAdresse() {
    return adresse(Endpunkt.DISCOVERY);
  }

  public URI jwksAdresse() {
    return adresse(Endpunkt.SCHLUESSEL);
  }

  public URI autorisierungsAdresse() {
    return adresse(Endpunkt.AUTORISIERUNG);
  }

  public URI tokenAdresse() {
    return adresse(Endpunkt.TOKEN);
  }

  public URI widerrufAdresse() {
    return adresse(Endpunkt.WIDERRUF);
  }

  public URI abmeldeAdresse() {
    return adresse(Endpunkt.ABMELDUNG);
  }

  private URI adresse(Endpunkt endpunkt) {
    return URI.create(issuer() + endpunkt.pfad);
  }

  public String clientId() {
    return CLIENT_ID;
  }

  /** Zufällig je Server. */
  public String clientGeheimnis() {
    return clientGeheimnis;
  }

  public Vertrauen vertrauen() {
    return vertrauen;
  }

  /**
   * Spielt den Browser am Autorisierungs-Endpunkt.
   *
   * @return das Ziel der Rückleitung mit {@code code} oder {@code error}
   * @throws IllegalStateException wenn der Server nicht weiterleitet, etwa bei fremder Rückgabeadresse
   */
  public URI anmelden(URI autorisierungsAnfrage) {
    try (var browser = vertrauen.neuerHttpClient()) {
      var antwort = browser.send(HttpRequest.newBuilder(autorisierungsAnfrage).timeout(Duration.ofSeconds(10)).build(),
          HttpResponse.BodyHandlers.discarding());
      return antwort.headers().firstValue("Location").map(URI::create).orElseThrow(
          () -> new IllegalStateException("Keine Rückleitung, Status " + antwort.statusCode()));
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException(e);
    }
  }

  // --- Steuerung ----------------------------------------------------------------------------------------------------

  /** Rückgabeadressen werden zeichengenau verglichen. {@code https://app.example.com/bff/callback} gilt immer. */
  public void erlaubeRueckadresse(String adresse) {
    rueckadressen.add(adresse);
  }

  /** Gilt für Access und ID Token neu ausgestellter Antworten; Standard 60 Sekunden. */
  public void setzeAccessTokenLaufzeit(Duration laufzeit) {
    ausgabe.setzeAccessTokenLaufzeit(laufzeit);
  }

  /**
   * Standard an: Jedes Refresh Token gilt einmal. Aus: Das Token bleibt gültig und die Antwort auf einen Refresh enthält
   * kein neues.
   */
  public void setzeRotation(boolean ein) {
    ausgabe.setzeRotation(ein);
  }

  /** Benutzer der folgenden Anmeldungen; Standard {@code anna}. */
  public void setzeBenutzer(String kennung, String anzeigename) {
    ausgabe.setzeBenutzer(kennung, anzeigename);
  }

  /** Beendet alle Anmeldungen, wie eine Sperrung durch die Verwaltung: Jeder Refresh wird abgelehnt. */
  public void verwerfeRefreshTokens() {
    ausgabe.verwerfeRefreshTokens();
  }

  /** Angebotene Verfahren zum Client-Nachweis; {@code null} lässt die Angabe in der Discovery weg. */
  public void setzeNachweisverfahren(List<String> verfahren) {
    nachweisverfahren = verfahren;
  }

  /** Folgende ID Tokens nennen diesen Aussteller statt des eigenen. */
  public void setzeAusstellerImIdToken(String aussteller) {
    ausgabe.setzeAusstellerImIdToken(aussteller);
  }

  public void stoere(Endpunkt endpunkt, Stoerung stoerung) {
    stoerungen.put(endpunkt, stoerung);
  }

  /** Hebt Störung und Haltepunkt des Endpunkts auf; angehaltene Anfragen enden ohne Antwort. */
  public void entstoere(Endpunkt endpunkt) {
    var stoerung = stoerungen.remove(endpunkt);
    if (stoerung != null) {
      stoerung.ende.countDown();
    }
    var halt = haltepunkte.remove(endpunkt);
    if (halt != null) {
      halt.verwirf();
    }
  }

  /** Ab jetzt warten alle Anfragen an den Endpunkt; zum Verzögern und zum Hängen. */
  public Haltepunkt halteAn(Endpunkt endpunkt) {
    var bisher = haltepunkte.remove(endpunkt);
    if (bisher != null) {
      bisher.verwirf();
    }
    var halt = new Haltepunkt(dieser -> haltepunkte.remove(endpunkt, dieser));
    haltepunkte.put(endpunkt, halt);
    return halt;
  }

  /** Wie {@link #halteAn} am Token-Endpunkt, aber nur für Refreshs: Logins laufen derweil weiter. */
  public Haltepunkt halteRefreshAn() {
    var halt = halteAn(Endpunkt.TOKEN);
    halt.nurRefresh = true;
    return halt;
  }

  /** Wert von {@code expires_in} in folgenden Token-Antworten, {@code null} lässt die Angabe weg. */
  public void setzeExpiresIn(Object angabe) {
    ausgabe.setzeExpiresIn(angabe);
  }

  /**
   * Für die Zeit zwischen zwei Tests: Störungen, Zähler, Codes, Tokens und Einstellungen wie nach dem Start; ein
   * gestoppter Server läuft wieder. Port, Schlüssel, Zertifikat, Client-Geheimnis und erlaubte Rückgabeadressen bleiben,
   * weil die Anwendung im Test mit ihnen gestartet wurde.
   *
   * <p>Wartet auf laufende Anfragen, damit sie weder Protokoll noch Zähler oder Tokens des nächsten Tests verändern.
   */
  public synchronized void zuruecksetzen() {
    // Erst freigeben, dann warten: Angehaltene Anfragen endeten sonst nie.
    for (var endpunkt : Endpunkt.values()) {
      entstoere(endpunkt);
    }
    laufend.writeLock().lock();
    try {
      aufrufe.values().forEach(zaehler -> zaehler.set(0));
      codeEinloesungen.set(0);
      refreshAufrufe.set(0);
      protokoll.clear();
      ausgabe.zuruecksetzen();
      nachweisverfahren = VERFAHREN;
    } finally {
      laufend.writeLock().unlock();
    }
    if (server == null) {
      starteWieder();
    }
  }

  /** Schließt den Port; Tokens und Zähler bleiben erhalten. */
  public synchronized void stoppe() {
    if (server == null) {
      return;
    }
    haltepunkte.values().forEach(Haltepunkt::verwirf);
    haltepunkte.clear();
    server.stop(0);
    server = null;
    ausfuehrer.shutdownNow();
    try {
      if (!ausfuehrer.awaitTermination(10, TimeUnit.SECONDS)) {
        throw new IllegalStateException("Threads des Test-Servers enden nicht");
      }
      for (var thread : threads) {
        thread.join(Duration.ofSeconds(10));
      }
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
    threads.removeIf(t -> !t.isAlive());
  }

  public synchronized void starteWieder() {
    if (geschlossen) {
      throw new IllegalStateException("Der Test-Server ist geschlossen");
    }
    if (server == null) {
      oeffne(port);
    }
  }

  @Override
  public synchronized void close() {
    if (geschlossen) {
      return;
    }
    stoppe();
    geschlossen = true;
    try {
      Files.deleteIfExists(vertrauen.truststore());
      Files.deleteIfExists(ordner);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  // --- Beobachtungen ------------------------------------------------------------------------------------------------

  /** Alle eingetroffenen Anfragen, auch gestörte und noch angehaltene. */
  public int aufrufe(Endpunkt endpunkt) {
    return aufrufe.get(endpunkt).get();
  }

  public int codeEinloesungen() {
    return codeEinloesungen.get();
  }

  /** Eingetroffene Anfragen mit {@code grant_type=refresh_token}, unabhängig vom Ergebnis. */
  public int refreshAufrufe() {
    return refreshAufrufe.get();
  }

  public int widerrufAufrufe() {
    return aufrufe(Endpunkt.WIDERRUF);
  }

  public int gueltigeRefreshTokens() {
    return ausgabe.gueltigeRefreshTokens();
  }

  /** Beantwortete Aufrufe in der Reihenfolge der Antworten. */
  public List<Aufruf> protokoll() {
    return List.copyOf(protokoll);
  }

  /**
   * Client-Geheimnis und alle ausgegebenen Codes und Tokens, um Logs und Antworten danach zu durchsuchen. Nie ausgeben,
   * auch nicht in Fehlermeldungen: nur mit {@code contains} prüfen und das Ergebnis als Wahrheitswert zusichern.
   */
  public List<String> geheimeWerte() {
    var werte = new ArrayList<String>();
    werte.add(clientGeheimnis);
    werte.addAll(ausgabe.ausgegebeneWerte());
    return werte;
  }

  long laufendeThreads() {
    return threads.stream().filter(Thread::isAlive).count();
  }

  // --- HTTP ---------------------------------------------------------------------------------------------------------

  private synchronized int oeffne(int wunschport) {
    try {
      var neu = HttpsServer.create(new InetSocketAddress("127.0.0.1", wunschport), 0);
      neu.setHttpsConfigurator(new HttpsConfigurator(zertifikat.serverKontext()));
      // Ein Thread je Anfrage, damit eine hängende Anfrage die übrigen nicht blockiert.
      ausfuehrer = Executors.newCachedThreadPool(aufgabe -> {
        var thread = new Thread(aufgabe, "test-identity-server");
        thread.setDaemon(true);
        threads.add(thread);
        return thread;
      });
      neu.setExecutor(ausfuehrer);
      neu.createContext("/", this::bearbeite);
      neu.start();
      server = neu;
      return neu.getAddress().getPort();
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  private record Antwort(int status, Map<String, String> kopf, String inhalt, String fehler) {
    static Antwort json(int status, Map<String, ?> werte) {
      return roh(status, JSONObjectUtils.toJSONString(werte), (String) werte.get("error"));
    }

    static Antwort roh(int status, String json, String fehler) {
      return new Antwort(status, Map.of("Content-Type", "application/json", "Cache-Control", "no-store"), json, fehler);
    }

    static Antwort fehler(int status, String code) {
      return json(status, Map.of("error", code));
    }

    static Antwort leer(int status) {
      return new Antwort(status, Map.of(), "", null);
    }
  }

  private record Anfrage(Endpunkt endpunkt, String methode, Map<String, String> parameter, String autorisierung) {
  }

  private void bearbeite(HttpExchange x) throws IOException {
    laufend.readLock().lock();
    try {
      verarbeite(x);
    } finally {
      laufend.readLock().unlock();
    }
  }

  private void verarbeite(HttpExchange x) throws IOException {
    // Ohne Antwort geschlossen heißt für den Client: Verbindungsabbruch.
    try (x) {
      var endpunkt = endpunkt(x.getRequestURI().getPath());
      if (endpunkt == null) {
        sende(x, Antwort.leer(404));
        return;
      }
      var roh = "POST".equals(x.getRequestMethod())
          ? new String(x.getRequestBody().readNBytes(64 * 1024), StandardCharsets.UTF_8)
          : x.getRequestURI().getRawQuery();
      var anfrage = new Anfrage(endpunkt, x.getRequestMethod(), parameter(roh),
          x.getRequestHeaders().getFirst("Authorization"));
      var grantTyp = endpunkt == Endpunkt.TOKEN ? anfrage.parameter().get("grant_type") : null;
      var nachweis = endpunkt == Endpunkt.TOKEN || endpunkt == Endpunkt.WIDERRUF ? nachweis(anfrage)
          : Aufruf.ClientNachweis.KEINER;
      var nummer = ausgabe.nummerVon(anfrage.parameter().getOrDefault(
          endpunkt == Endpunkt.WIDERRUF ? "token" : "refresh_token", ""));

      // Zählen vor Störung und Haltepunkt, damit auch hängende Aufrufe sichtbar sind.
      aufrufe.get(endpunkt).incrementAndGet();
      if ("refresh_token".equals(grantTyp)) {
        refreshAufrufe.incrementAndGet();
      } else if ("authorization_code".equals(grantTyp)) {
        codeEinloesungen.incrementAndGet();
      }

      var nachKopf = stoerungen.get(endpunkt);
      if (nachKopf != null && (nachKopf.art == Stoerung.Art.TROEPFELN || nachKopf.art == Stoerung.Art.ABBRUCH_NACH_KOPF)) {
        protokoll.add(new Aufruf(endpunkt, grantTyp, nachweis, nummer, 200, null));
        sendeUnvollstaendig(x, nachKopf);
        return;
      }

      Antwort antwort = null;
      var halt = haltepunkte.get(endpunkt);
      if (halt == null || halt.nurRefresh && !"refresh_token".equals(grantTyp) || halt.halte()) {
        antwort = antworte(anfrage);
      }
      vorDemProtokollieren.run();
      protokoll.add(new Aufruf(endpunkt, grantTyp, nachweis, nummer, antwort == null ? 0 : antwort.status(),
          antwort == null ? null : antwort.fehler()));
      if (antwort != null) {
        sende(x, antwort);
      }
    }
  }

  /** @return {@code null} für einen Verbindungsabbruch */
  private Antwort antworte(Anfrage anfrage) {
    var stoerung = stoerungen.get(anfrage.endpunkt());
    if (stoerung != null) {
      return switch (stoerung.art) {
        case ABBRUCH, ABBRUCH_NACH_KOPF, TROEPFELN -> null;
        case ANTWORT -> Antwort.roh(stoerung.status, stoerung.inhalt, null);
        case WEITERLEITUNG -> new Antwort(302, Map.of("Location", stoerung.inhalt), "", null);
        case SERVERFEHLER -> Antwort.leer(stoerung.status);
        case ABLEHNUNG -> anfrage.endpunkt() == Endpunkt.AUTORISIERUNG
            ? autorisiere(anfrage.parameter(), stoerung.fehlercode)
            : Antwort.fehler(stoerung.status, stoerung.fehlercode);
      };
    }
    var erwarteteMethode = switch (anfrage.endpunkt()) {
      case TOKEN, WIDERRUF -> "POST";
      default -> "GET";
    };
    if (!erwarteteMethode.equals(anfrage.methode())) {
      return Antwort.leer(405);
    }
    return switch (anfrage.endpunkt()) {
      case DISCOVERY -> discovery();
      case SCHLUESSEL -> Antwort.roh(200, ausgabe.schluesselAlsJson(), null);
      case AUTORISIERUNG -> autorisiere(anfrage.parameter(), null);
      case TOKEN -> token(anfrage);
      case WIDERRUF -> widerruf(anfrage);
      case ABMELDUNG -> Antwort.leer(200);
    };
  }

  private Antwort discovery() {
    var werte = new HashMap<String, Object>();
    werte.put("issuer", issuer());
    werte.put("authorization_endpoint", autorisierungsAdresse().toString());
    werte.put("token_endpoint", tokenAdresse().toString());
    werte.put("jwks_uri", jwksAdresse().toString());
    werte.put("revocation_endpoint", widerrufAdresse().toString());
    werte.put("end_session_endpoint", abmeldeAdresse().toString());
    werte.put("response_types_supported", List.of("code"));
    werte.put("grant_types_supported", List.of("authorization_code", "refresh_token"));
    werte.put("subject_types_supported", List.of("public"));
    werte.put("scopes_supported", List.of("openid", "profile"));
    werte.put("id_token_signing_alg_values_supported", List.of("RS256"));
    werte.put("code_challenge_methods_supported", List.of("S256"));
    if (nachweisverfahren != null) {
      werte.put("token_endpoint_auth_methods_supported", nachweisverfahren);
    }
    werte.put("revocation_endpoint_auth_methods_supported", List.of("client_secret_basic", "client_secret_post"));
    return Antwort.json(200, werte);
  }

  private Antwort autorisiere(Map<String, String> p, String erzwungenerFehler) {
    var rueckadresse = p.getOrDefault("redirect_uri", "");
    // Bei unbekanntem Client oder Ziel nie weiterleiten, sonst wäre der Server ein offener Redirector.
    if (!CLIENT_ID.equals(p.get("client_id")) || !rueckadressen.contains(rueckadresse)) {
      return Antwort.fehler(400, "invalid_request");
    }
    var fehler = erzwungenerFehler;
    if (fehler == null) {
      if (!"code".equals(p.get("response_type"))) {
        fehler = "unsupported_response_type";
      } else if (!List.of(p.getOrDefault("scope", "").split(" ")).contains("openid")) {
        fehler = "invalid_scope";
      } else if (p.getOrDefault("state", "").isEmpty() || p.getOrDefault("nonce", "").isEmpty()
          || p.getOrDefault("code_challenge", "").isEmpty() || !"S256".equals(p.get("code_challenge_method"))) {
        fehler = "invalid_request";
      }
    }
    var ziel = new StringBuilder(rueckadresse).append(rueckadresse.contains("?") ? '&' : '?');
    if (fehler == null) {
      ziel.append("code=").append(ausgabe.neuerCode(p.get("code_challenge"), p.get("nonce"), rueckadresse));
    } else {
      ziel.append("error=").append(kodiert(fehler));
    }
    if (p.containsKey("state")) {
      ziel.append("&state=").append(kodiert(p.get("state")));
    }
    return new Antwort(302, Map.of("Location", ziel.toString(), "Cache-Control", "no-store"), "", fehler);
  }

  private Antwort token(Anfrage anfrage) {
    if (!clientAusgewiesen(anfrage)) {
      return Antwort.fehler(401, "invalid_client");
    }
    var p = anfrage.parameter();
    var antwort = switch (p.getOrDefault("grant_type", "")) {
      case "authorization_code" -> ausgabe.loeseCodeEin(p.getOrDefault("code", ""), p.get("redirect_uri"),
          p.getOrDefault("code_verifier", ""), issuer(), CLIENT_ID);
      case "refresh_token" -> ausgabe.erneuere(p.getOrDefault("refresh_token", ""), issuer(), CLIENT_ID);
      default -> Map.<String, Object>of("error", "unsupported_grant_type");
    };
    if (antwort == null) {
      return Antwort.fehler(400, "invalid_grant");
    }
    return Antwort.json(antwort.containsKey("error") ? 400 : 200, antwort);
  }

  /** RFC 7009: Auch ein unbekanntes Token ergibt 200. */
  private Antwort widerruf(Anfrage anfrage) {
    if (!clientAusgewiesen(anfrage)) {
      return Antwort.fehler(401, "invalid_client");
    }
    var token = anfrage.parameter().get("token");
    if (token == null) {
      return Antwort.fehler(400, "invalid_request");
    }
    ausgabe.widerrufe(token);
    return Antwort.leer(200);
  }

  private static Aufruf.ClientNachweis nachweis(Anfrage anfrage) {
    if (anfrage.autorisierung() != null && anfrage.autorisierung().startsWith("Basic ")) {
      return Aufruf.ClientNachweis.BASIC;
    }
    return anfrage.parameter().containsKey("client_secret") ? Aufruf.ClientNachweis.FORMULAR
        : Aufruf.ClientNachweis.KEINER;
  }

  private boolean clientAusgewiesen(Anfrage anfrage) {
    var p = anfrage.parameter();
    return switch (nachweis(anfrage)) {
      // Genau ein Verfahren je Anfrage (RFC 6749 2.3).
      case BASIC -> !p.containsKey("client_secret") && basicStimmt(anfrage.autorisierung().substring(6));
      case FORMULAR -> anfrage.autorisierung() == null && CLIENT_ID.equals(p.get("client_id"))
          && geheimnisStimmt(p.get("client_secret"));
      case KEINER -> false;
    };
  }

  private boolean basicStimmt(String kodiert) {
    try {
      var teile = new String(Base64.getDecoder().decode(kodiert), StandardCharsets.UTF_8).split(":", 2);
      // RFC 6749 2.3.1: Kennung und Geheimnis sind vor Base64 zusätzlich wie im Formular kodiert.
      return teile.length == 2 && CLIENT_ID.equals(URLDecoder.decode(teile[0], StandardCharsets.UTF_8))
          && geheimnisStimmt(URLDecoder.decode(teile[1], StandardCharsets.UTF_8));
    } catch (IllegalArgumentException e) {
      return false;
    }
  }

  private boolean geheimnisStimmt(String vorgelegt) {
    // Vergleich in gleichbleibender Zeit, wie es ein echter Server tun muss.
    return MessageDigest.isEqual(clientGeheimnis.getBytes(StandardCharsets.UTF_8),
        vorgelegt.getBytes(StandardCharsets.UTF_8));
  }

  private static Endpunkt endpunkt(String pfad) {
    for (var endpunkt : Endpunkt.values()) {
      if (pfad.equals(REALM + endpunkt.pfad)) {
        return endpunkt;
      }
    }
    return null;
  }

  // Die angekündigte Länge wird nie erreicht.
  private static void sendeUnvollstaendig(HttpExchange x, Stoerung stoerung) throws IOException {
    x.getResponseHeaders().set("Content-Type", "application/json");
    x.sendResponseHeaders(200, 10_000);
    var aus = x.getResponseBody();
    aus.write('{');
    aus.flush();
    if (stoerung.art == Stoerung.Art.TROEPFELN) {
      try {
        // Das Ende bleibt nach höchstens 20 Sekunden auch ohne Zurücksetzen erreicht.
        for (var i = 0; i < 200 && !stoerung.ende.await(100, TimeUnit.MILLISECONDS); i++) {
          aus.write(' ');
          aus.flush();
        }
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
      }
    }
  }

  private static void sende(HttpExchange x, Antwort antwort) throws IOException {
    antwort.kopf().forEach(x.getResponseHeaders()::set);
    var daten = antwort.inhalt().getBytes(StandardCharsets.UTF_8);
    x.sendResponseHeaders(antwort.status(), daten.length == 0 ? -1 : daten.length);
    if (daten.length > 0) {
      x.getResponseBody().write(daten);
    }
  }

  private static Map<String, String> parameter(String kodiert) {
    var werte = new HashMap<String, String>();
    if (kodiert != null) {
      for (var paar : kodiert.split("&")) {
        var teile = paar.split("=", 2);
        try {
          werte.put(URLDecoder.decode(teile[0], StandardCharsets.UTF_8),
              teile.length > 1 ? URLDecoder.decode(teile[1], StandardCharsets.UTF_8) : "");
        } catch (IllegalArgumentException e) {
          // Kaputte Kodierung: Parameter verwerfen, ohne den Wert in eine Meldung zu übernehmen.
        }
      }
    }
    return werte;
  }

  private static String kodiert(String wert) {
    return URLEncoder.encode(wert, StandardCharsets.UTF_8);
  }

  /** 256 Bit, als Base64url. */
  static String zufall() {
    var bytes = new byte[32];
    new SecureRandom().nextBytes(bytes);
    return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
  }
}
