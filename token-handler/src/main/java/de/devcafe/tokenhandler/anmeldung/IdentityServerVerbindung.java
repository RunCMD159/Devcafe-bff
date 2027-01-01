package de.devcafe.tokenhandler.anmeldung;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import javax.net.ssl.SSLContext;
import org.springframework.http.HttpMethod;
import org.springframework.http.client.ClientHttpRequestFactory;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.http.converter.FormHttpMessageConverter;
import org.springframework.security.oauth2.client.http.OAuth2ErrorResponseErrorHandler;
import org.springframework.security.oauth2.core.endpoint.DefaultMapOAuth2AccessTokenResponseConverter;
import org.springframework.security.oauth2.core.http.converter.OAuth2AccessTokenResponseHttpMessageConverter;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.RestClient;

/**
 * Die eine Stelle für alle Aufrufe der Library an den Identity Server: Angaben (Discovery), Tokens und Schlüssel.
 *
 * <p>Zeitlimit, damit ein hängender Identity Server keine Anfragen ansammelt. Keine Weiterleitungen, damit Code,
 * Tokens und Client-Secret nie an eine andere Adresse gehen. Zertifikat und Hostname werden immer geprüft.
 */
public class IdentityServerVerbindung {

  static final Duration ZEITLIMIT = Duration.ofSeconds(5);

  // expires_in ist nur empfohlen (RFC 6749 5.1). 60 Sekunden sind kurz wie die Tokens der Demo (REQ-054): Ein in
  // Wahrheit kürzeres Token wird bald erneuert, ein längeres nur öfter als nötig.
  private static final Duration LAUFZEIT_OHNE_ANGABE = Duration.ofSeconds(60);

  private final ClientHttpRequestFactory anfragen;

  /** @param vertrauen eigenes Vertrauen, etwa im Test, oder {@code null} für den Truststore der JVM */
  public IdentityServerVerbindung(SSLContext vertrauen) {
    var bau = HttpClient.newBuilder().connectTimeout(ZEITLIMIT).followRedirects(HttpClient.Redirect.NEVER);
    if (vertrauen != null) {
      bau.sslContext(vertrauen);
    }
    var fabrik = new JdkClientHttpRequestFactory(bau.build());
    fabrik.setReadTimeout(ZEITLIMIT);
    anfragen = fabrik;
  }

  public ClientHttpRequestFactory anfragen() {
    return anfragen;
  }

  /** Client für den Token-Endpunkt, beim Einlösen des Codes wie beim Refresh. */
  RestClient tokenAbruf() {
    return RestClient.builder()
        .requestFactory(anfragen)
        .configureMessageConverters(c -> c
            .addCustomConverter(new FormHttpMessageConverter())
            .addCustomConverter(tokenAntwort()))
        .defaultStatusHandler(new Fehlerstatus())
        .build();
  }

  private static OAuth2AccessTokenResponseHttpMessageConverter tokenAntwort() {
    var standard = new DefaultMapOAuth2AccessTokenResponseConverter();
    var konverter = new OAuth2AccessTokenResponseHttpMessageConverter();
    konverter.setAccessTokenResponseConverter(angaben -> standard.convert(mitLaufzeit(angaben)));
    return konverter;
  }

  // Ohne brauchbares expires_in nimmt Spring 1 Sekunde an, und jede Anfrage löste einen Refresh aus.
  private static Map<String, Object> mitLaufzeit(Map<String, Object> angaben) {
    try {
      if (Long.parseLong(String.valueOf(angaben.get("expires_in"))) > 0) {
        return angaben;
      }
    } catch (NumberFormatException e) {
      // Fehlt oder ist keine Zahl: wie unten.
    }
    var ergaenzt = new HashMap<>(angaben);
    ergaenzt.put("expires_in", LAUFZEIT_OHNE_ANGABE.toSeconds());
    return ergaenzt;
  }

  // Spring liest aus jeder Fehlerantwort nur einen OAuth-Fehler und verliert den Status. Ein 5xx bleibt hier erkennbar:
  // Es ist eine Störung und sagt nichts über Code oder Refresh Token (REQ-041), auch wenn der Inhalt anderes behauptet.
  private static final class Fehlerstatus extends OAuth2ErrorResponseErrorHandler {
    @Override
    public void handleError(URI adresse, HttpMethod methode, ClientHttpResponse antwort) throws IOException {
      if (antwort.getStatusCode().is5xxServerError()) {
        throw new HttpServerErrorException(antwort.getStatusCode());
      }
      super.handleError(adresse, methode, antwort);
    }
  }
}
