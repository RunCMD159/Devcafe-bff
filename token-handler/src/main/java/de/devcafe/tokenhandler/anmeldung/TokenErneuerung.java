package de.devcafe.tokenhandler.anmeldung;

import de.devcafe.tokenhandler.AccessTokenNichtVerfuegbar;
import de.devcafe.tokenhandler.AccessTokens;
import de.devcafe.tokenhandler.Sitzung;
import de.devcafe.tokenhandler.SitzungBeendet;
import de.devcafe.tokenhandler.ablage.Sitzungen;
import de.devcafe.tokenhandler.web.SitzungsAnmeldung;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.UnaryOperator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClient;
import org.springframework.security.oauth2.client.endpoint.OAuth2AccessTokenResponseClient;
import org.springframework.security.oauth2.client.endpoint.OAuth2RefreshTokenGrantRequest;
import org.springframework.security.oauth2.client.endpoint.RestClientRefreshTokenTokenResponseClient;
import org.springframework.security.oauth2.core.OAuth2AccessToken;
import org.springframework.security.oauth2.core.OAuth2AuthorizationException;
import org.springframework.security.oauth2.core.endpoint.OAuth2AccessTokenResponse;

/**
 * Erneuert abgelaufene Access Tokens (REQ-038). Je Session läuft höchstens ein Refresh: Ein zweiter legte bei Rotation
 * ein verbrauchtes Refresh Token vor, und der Identity Server beendete die ganze Anmeldung (REQ-039).
 *
 * <p>Das gilt nur innerhalb einer Instanz (NFR-020).
 */
public class TokenErneuerung implements AccessTokens {

  private static final Logger LOG = LoggerFactory.getLogger(TokenErneuerung.class);

  private static final Duration VORLAUF = Duration.ofSeconds(10);
  // Der laufende Aufruf endet nach dem Zeitlimit der Verbindung. Die Reserve greift nur, wenn etwa die Ablage hängt.
  private static final Duration WARTEZEIT = IdentityServerVerbindung.ZEITLIMIT.plusMillis(500);

  private final Sitzungen sitzungen;
  private final OAuth2AccessTokenResponseClient<OAuth2RefreshTokenGrantRequest> abruf;
  // Nur laufende Erneuerungen: Jeder Eintrag verschwindet mit ihrem Ende, der Speicher wächst also nicht.
  private final ConcurrentHashMap<String, CompletableFuture<OAuth2AccessToken>> laufend = new ConcurrentHashMap<>();
  private final AtomicInteger wartende = new AtomicInteger();

  public TokenErneuerung(Sitzungen sitzungen, IdentityServerVerbindung verbindung) {
    this.sitzungen = sitzungen;
    var client = new RestClientRefreshTokenTokenResponseClient();
    client.setRestClient(verbindung.tokenAbruf());
    this.abruf = client;
  }

  @Override
  public OAuth2AccessToken gueltiges() {
    if (!(SecurityContextHolder.getContext().getAuthentication() instanceof SitzungsAnmeldung anmeldung)) {
      throw new SitzungBeendet(false);
    }
    var token = anmeldung.sitzung().client().getAccessToken();
    return gilt(token) ? token : einmalJeSession(anmeldung.kennung());
  }

  /** Anfragen, die gerade auf die Erneuerung einer anderen warten; für Tests. */
  public int wartende() {
    return wartende.get();
  }

  private OAuth2AccessToken einmalJeSession(String kennung) {
    var eigene = new CompletableFuture<OAuth2AccessToken>();
    var andere = laufend.putIfAbsent(kennung, eigene);
    if (andere != null) {
      return warte(andere);
    }
    // Erst austragen, dann das Ergebnis melden: Wer danach kommt, liest die Session selbst neu.
    try {
      var token = erneuere(kennung);
      laufend.remove(kennung, eigene);
      eigene.complete(token);
      return token;
    } catch (RuntimeException e) {
      laufend.remove(kennung, eigene);
      eigene.completeExceptionally(e);
      throw e;
    } finally {
      // Nur nach einem Error noch offen; sonst wirkungslos.
      laufend.remove(kennung, eigene);
      eigene.completeExceptionally(new AccessTokenNichtVerfuegbar());
    }
  }

  // Wartende teilen auch den Fehlschlag. Nacheinander selbst zu versuchen, dauerte je Anfrage wieder das Zeitlimit.
  private OAuth2AccessToken warte(CompletableFuture<OAuth2AccessToken> andere) {
    wartende.incrementAndGet();
    try {
      return andere.get(WARTEZEIT.toMillis(), TimeUnit.MILLISECONDS);
    } catch (ExecutionException e) {
      // Je Anfrage eine eigene Ausnahme.
      if (e.getCause() instanceof SitzungBeendet beendet) {
        throw new SitzungBeendet(beendet.cookieLoeschen());
      }
      throw new AccessTokenNichtVerfuegbar();
    } catch (TimeoutException e) {
      throw new AccessTokenNichtVerfuegbar();
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new AccessTokenNichtVerfuegbar();
    } finally {
      wartende.decrementAndGet();
    }
  }

  private OAuth2AccessToken erneuere(String kennung) {
    try {
      return erneuereGespeicherte(kennung);
    } catch (SitzungBeendet e) {
      throw e;
    } catch (RuntimeException e) {
      // Alles andere ist eine Störung, auch 4xx wie invalid_client (falsche Einrichtung) und eine unbrauchbare Antwort:
      // Über das Refresh Token sagt das nichts, die Session bleibt. Nur Art und Klasse ins Log, Meldungen und Ursachen
      // können Antworten oder Kennungen nennen (NFR-016).
      LOG.warn("Erneuerung des Access Token fehlgeschlagen: {} ({})", LoginFehler.art(e),
          NestedExceptionUtils.getMostSpecificCause(e).getClass().getSimpleName());
      throw new AccessTokenNichtVerfuegbar();
    }
  }

  private OAuth2AccessToken erneuereGespeicherte(String kennung) {
    // Neu lesen: Der Stand vom Beginn der Anfrage kann überholt sein. Das zählt nicht als eigene Aktivität.
    var client = sitzungen.lesen(kennung, false).orElseThrow(() -> new SitzungBeendet(false)).client();
    if (gilt(client.getAccessToken())) {
      return client.getAccessToken();
    }
    if (client.getRefreshToken() == null) {
      throw beende(kennung, "kein Refresh Token");
    }
    var beginn = sitzungen.jetzt();
    OAuth2AccessTokenResponse antwort;
    try {
      antwort = abruf.getTokenResponse(new OAuth2RefreshTokenGrantRequest(client.getClientRegistration(),
          client.getAccessToken(), client.getRefreshToken()));
    } catch (OAuth2AuthorizationException e) {
      // Nur das sagt, dass das Refresh Token nicht mehr gilt (REQ-040). Ein 5xx kommt nie so an.
      if ("invalid_grant".equals(e.getError().getErrorCode())) {
        throw beende(kennung, "invalid_grant");
      }
      throw e;
    }
    // Das ID Token der Antwort bleibt ungenutzt und damit ungeprüft: Als Hinweis beim Logout genügt das erste.
    var neu = new OAuth2AuthorizedClient(client.getClientRegistration(), client.getPrincipalName(),
        LoginErfolg.aufUhr(antwort.getAccessToken(), beginn),
        antwort.getRefreshToken() != null ? antwort.getRefreshToken() : client.getRefreshToken());
    var gespeichert = speichere(kennung, neu);
    // Erst jetzt: Scheitert das Speichern, ist die Warnung der einzige Eintrag zu diesem Refresh (REQ-053).
    LOG.info("Access Token erneuert.");
    if (gespeichert.isEmpty()) {
      // Inzwischen abgemeldet oder abgelaufen: Die Session entsteht nicht neu.
      verwerfe(neu);
      throw new SitzungBeendet(false);
    }
    return neu.getAccessToken();
  }

  // Das alte Refresh Token ist jetzt verbraucht, das neue gibt es nur hier. Ein zweiter Versuch ist gefahrlos: Er
  // ersetzt dasselbe und nur in einer vorhandenen Session. Scheitert auch er, ist das neue Token verloren, und der
  // nächste Refresh beendet bei Rotation die Session. Ein Zwischenspeicher neben der Ablage wäre dem Logout entzogen.
  private Optional<Sitzung> speichere(String kennung, OAuth2AuthorizedClient neu) {
    UnaryOperator<Sitzung> ersetzen =
        alt -> new Sitzung(neu, alt.idToken(), alt.anzeigename(), alt.erstellt(), alt.zuletztBenutzt());
    try {
      return sitzungen.aendern(kennung, ersetzen);
    } catch (RuntimeException erster) {
      try {
        return sitzungen.aendern(kennung, ersetzen);
      } catch (RuntimeException zweiter) {
        verwerfe(neu);
        throw zweiter;
      }
    }
  }

  /**
   * Tokens, die in keine Session mehr kommen, weil sie endete oder das Speichern scheiterte. T-032 widerruft hier das
   * Refresh Token (REQ-042).
   */
  private void verwerfe(OAuth2AuthorizedClient verwaist) {
    // Noch ohne Widerruf.
  }

  private SitzungBeendet beende(String kennung, String grund) {
    // Nur wer die Session selbst entfernt hat, darf das Cookie löschen: War sie schon weg, etwa durch einen neuen Login,
    // gehört das Cookie im Browser inzwischen zu dessen Session.
    var entfernt = sitzungen.loeschen(kennung).isPresent();
    LOG.warn("Erneuerung des Access Token fehlgeschlagen: {}, {}.", grund,
        entfernt ? "Session beendet" : "Session bestand nicht mehr");
    return new SitzungBeendet(entfernt);
  }

  private boolean gilt(OAuth2AccessToken token) {
    Instant ablauf = token.getExpiresAt();
    if (ablauf == null) {
      return false;
    }
    // Höchstens die halbe Laufzeit: Sonst wäre ein kurzlebiges Token schon bei der Ausgabe fällig.
    var vorlauf = VORLAUF;
    if (token.getIssuedAt() != null) {
      var haelfte = Duration.between(token.getIssuedAt(), ablauf).dividedBy(2);
      vorlauf = haelfte.compareTo(VORLAUF) < 0 ? haelfte : VORLAUF;
    }
    return sitzungen.jetzt().plus(vorlauf).isBefore(ablauf);
  }
}
