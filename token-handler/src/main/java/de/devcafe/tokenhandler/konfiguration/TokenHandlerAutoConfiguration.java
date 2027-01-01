package de.devcafe.tokenhandler.konfiguration;

import de.devcafe.tokenhandler.SitzungsAblage;
import de.devcafe.tokenhandler.ablage.Ablaufregeln;
import de.devcafe.tokenhandler.ablage.Aufraeumer;
import de.devcafe.tokenhandler.ablage.OffeneLogins;
import de.devcafe.tokenhandler.ablage.Sitzungen;
import de.devcafe.tokenhandler.ablage.SpeicherSitzungsAblage;
import java.time.Clock;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Conditional;
import org.springframework.context.annotation.Import;

/**
 * Auto-Konfiguration der Library. Sie läuft vor den Auto-Konfigurationen von Spring Boot für OAuth2 und Security, damit
 * {@link LibraryZustaendig} nur die Beans der Anwendung sieht.
 *
 * <p>Für die Ablaufzeiten gilt UTC. Nur eine Bean namens {@code tokenHandlerUhr} ersetzt diese Uhr (für Tests): Eine
 * beliebige, etwa feste Uhr der Anwendung würde den Ablauf unbemerkt aushebeln.
 */
@AutoConfiguration(beforeName = {
    "org.springframework.boot.security.oauth2.client.autoconfigure.OAuth2ClientAutoConfiguration",
    "org.springframework.boot.security.oauth2.client.autoconfigure.servlet.OAuth2ClientWebSecurityAutoConfiguration",
    "org.springframework.boot.security.autoconfigure.web.servlet.ServletWebSecurityAutoConfiguration"})
@Conditional(LibraryZustaendig.class)
@EnableConfigurationProperties(TokenHandlerEinstellungen.class)
@Import(FilterkettenKonfiguration.class)
public class TokenHandlerAutoConfiguration {

  private final TokenHandlerEinstellungen einstellungen;

  TokenHandlerAutoConfiguration(TokenHandlerEinstellungen einstellungen) {
    // Vor jeder Bean: Mit fehlenden oder unsicheren Angaben startet nichts (REQ-048).
    einstellungen.pruefe();
    this.einstellungen = einstellungen;
  }

  @Bean
  Ablaufregeln ablaufregeln() {
    var grenzen = einstellungen.sitzung();
    return new Ablaufregeln(grenzen.inaktivitaet(), grenzen.hoechstdauer());
  }

  @Bean
  @ConditionalOnMissingBean(SitzungsAblage.class)
  SpeicherSitzungsAblage sitzungsAblage(Ablaufregeln regeln, @Qualifier("tokenHandlerUhr") ObjectProvider<Clock> uhr) {
    return new SpeicherSitzungsAblage(regeln, uhr(uhr));
  }

  @Bean
  Sitzungen sitzungen(SitzungsAblage ablage, Ablaufregeln regeln,
      @Qualifier("tokenHandlerUhr") ObjectProvider<Clock> uhr) {
    return new Sitzungen(ablage, regeln, uhr(uhr));
  }

  @Bean
  OffeneLogins offeneLogins(@Qualifier("tokenHandlerUhr") ObjectProvider<Clock> uhr) {
    var grenzen = einstellungen.offeneLogins();
    return new OffeneLogins(uhr(uhr), grenzen.gueltigkeit(), grenzen.hoechstzahl());
  }

  @Bean
  Aufraeumer aufraeumer(OffeneLogins logins, ObjectProvider<SpeicherSitzungsAblage> speicher) {
    return new Aufraeumer(einstellungen.aufraeumIntervall(), () -> {
      logins.aufraeumen();
      speicher.ifAvailable(SpeicherSitzungsAblage::aufraeumen);
    });
  }

  private static Clock uhr(ObjectProvider<Clock> uhr) {
    return uhr.getIfAvailable(Clock::systemUTC);
  }
}
