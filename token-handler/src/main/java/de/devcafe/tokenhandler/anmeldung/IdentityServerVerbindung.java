package de.devcafe.tokenhandler.anmeldung;

import java.net.http.HttpClient;
import java.time.Duration;
import javax.net.ssl.SSLContext;
import org.springframework.http.client.ClientHttpRequestFactory;
import org.springframework.http.client.JdkClientHttpRequestFactory;

/**
 * Die eine Stelle für alle Aufrufe der Library an den Identity Server: Angaben (Discovery), Tokens und Schlüssel.
 *
 * <p>Zeitlimit, damit ein hängender Identity Server keine Anfragen ansammelt. Keine Weiterleitungen, damit Code,
 * Tokens und Client-Secret nie an eine andere Adresse gehen. Zertifikat und Hostname werden immer geprüft.
 */
public class IdentityServerVerbindung {

  static final Duration ZEITLIMIT = Duration.ofSeconds(5);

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
}
