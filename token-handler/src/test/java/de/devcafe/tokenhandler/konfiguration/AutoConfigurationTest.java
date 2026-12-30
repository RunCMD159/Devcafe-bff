package de.devcafe.tokenhandler.konfiguration;

import static org.assertj.core.api.Assertions.assertThat;

import de.devcafe.tokenhandler.Sitzung;
import de.devcafe.tokenhandler.SitzungsAblage;
import de.devcafe.tokenhandler.ablage.Aufraeumer;
import de.devcafe.tokenhandler.ablage.OffeneLogins;
import de.devcafe.tokenhandler.ablage.Sitzungen;
import de.devcafe.tokenhandler.ablage.SpeicherSitzungsAblage;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.UnaryOperator;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.context.annotation.ImportCandidates;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClient;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.OAuth2AccessToken;
import org.springframework.security.web.SecurityFilterChain;

class AutoConfigurationTest {

  private static final String SECRET = "ganz-geheimes-secret";

  private final ApplicationContextRunner kontext = new ApplicationContextRunner()
      .withConfiguration(AutoConfigurations.of(TokenHandlerAutoConfiguration.class));

  private static final String[] GUELTIG = {
      "token-handler.issuer=https://login.example.com/realms/devcafe",
      "token-handler.client-id=bestell-bff",
      "token-handler.client-secret=" + SECRET,
      "token-handler.redirect-uri=https://app.example.com/bff/callback"};

  private ApplicationContextRunner gueltig() {
    return kontext.withPropertyValues(GUELTIG);
  }

  private static String meldungen(Throwable fehler) {
    var text = new StringWriter();
    fehler.printStackTrace(new PrintWriter(text));
    return text.toString();
  }

  @Test
  @DisplayName("REQ-048: Die Auto-Konfiguration ist auf dem Weg von Spring Boot angemeldet")
  void angemeldet() {
    assertThat(ImportCandidates.load(AutoConfiguration.class, getClass().getClassLoader()).getCandidates())
        .contains(TokenHandlerAutoConfiguration.class.getName());
  }

  @Test
  @DisplayName("REQ-048: Mit vollständiger Konfiguration startet die Anwendung mit sicheren Voreinstellungen")
  void voreinstellungen() {
    gueltig().run(k -> {
      assertThat(k).hasNotFailed().hasSingleBean(SpeicherSitzungsAblage.class).hasSingleBean(Sitzungen.class)
          .hasSingleBean(OffeneLogins.class).hasSingleBean(Aufraeumer.class);
      var e = k.getBean(TokenHandlerEinstellungen.class);
      assertThat(e.scopes()).containsExactly("openid", "profile");
      assertThat(e.geschuetztePfade()).containsExactly("/api/**");
      assertThat(e.logoutRedirectUri()).isEqualTo("https://app.example.com/");
      assertThat(e.sitzung().inaktivitaet()).hasMinutes(30);
      assertThat(e.sitzung().hoechstdauer()).hasHours(8);
      assertThat(e.offeneLogins().gueltigkeit()).hasMinutes(10);
      assertThat(e.offeneLogins().hoechstzahl()).isEqualTo(1000);
      assertThat(e.aufraeumIntervall()).hasMinutes(1);
      assertThat(e.toString()).doesNotContain(SECRET);
    });
  }

  @ParameterizedTest
  @ValueSource(strings = {"issuer", "client-id", "client-secret", "redirect-uri"})
  @DisplayName("REQ-048: Fehlt eine Pflichtangabe, bricht der Start ab und nennt sie, aber kein Secret")
  void pflichtangabeFehlt(String name) {
    var werte = java.util.Arrays.stream(GUELTIG).filter(w -> !w.startsWith("token-handler." + name + "="))
        .toArray(String[]::new);
    kontext.withPropertyValues(werte).run(k -> {
      assertThat(k).hasFailed();
      assertThat(k.getStartupFailure()).rootCause().hasMessageContaining("token-handler." + name);
      assertThat(meldungen(k.getStartupFailure())).doesNotContain(SECRET);
    });
  }

  @ParameterizedTest
  @CsvSource(delimiter = '|', value = {
      "issuer|http://login.example.com/realms/devcafe",
      "issuer|login.example.com",
      "issuer|https:///realms",
      "issuer|https://nutzer:ganz-geheimes-secret@login.example.com",
      "issuer|https://login.example.com?a=b",
      "issuer|ht tps://ganz-geheimes-secret",
      "client-id|' '",
      "client-secret|' '",
      "redirect-uri|http://app.example.com/bff/callback",
      "redirect-uri|https://app.example.com/anderswo",
      "redirect-uri|https://app.example.com/bff/callback?x=1",
      "logout-redirect-uri|http://app.example.com/",
      "scopes|profile",
      "geschuetzte-pfade|''",
      "geschuetzte-pfade|api/**",
      "sitzung.inaktivitaet|0s",
      "sitzung.inaktivitaet|31m",
      "sitzung.hoechstdauer|9h",
      "sitzung.hoechstdauer|-1h",
      "offene-logins.gueltigkeit|11m",
      "offene-logins.hoechstzahl|0",
      "aufraeum-intervall|0s",
      "aufraeum-intervall|1h"})
  @DisplayName("REQ-048: Eine unsichere oder unbrauchbare Angabe bricht den Start ab und nennt nur die Einstellung")
  void unsicher(String name, String wert) {
    gueltig().withPropertyValues("token-handler." + name + "=" + wert).run(k -> {
      assertThat(k).hasFailed();
      assertThat(k.getStartupFailure()).rootCause().hasMessageContaining("token-handler." + name);
      assertThat(meldungen(k.getStartupFailure())).doesNotContain(SECRET);
    });
  }

  @Test
  @DisplayName("REQ-048: Ohne jede Einstellung startet eine Anwendung mit der Library nicht")
  void ohneEinstellungen() {
    kontext.run(k -> assertThat(k).hasFailed().getFailure().rootCause().hasMessageContaining("token-handler.issuer"));
  }

  private static ClientRegistrationRepository eigeneRegistrierung() {
    return id -> null;
  }

  private static SecurityFilterChain eigeneKette() {
    return org.mockito.Mockito.mock(SecurityFilterChain.class);
  }

  @Test
  @DisplayName("REQ-048: Regelt eine Anwendung Login und Schutz selbst und setzt nichts, bleibt die Library inaktiv")
  void anwendungRegeltSelbst() {
    kontext.withBean(ClientRegistrationRepository.class, AutoConfigurationTest::eigeneRegistrierung)
        .withBean(SecurityFilterChain.class, AutoConfigurationTest::eigeneKette)
        .run(k -> assertThat(k).hasNotFailed().doesNotHaveBean(SitzungsAblage.class)
            .doesNotHaveBean(TokenHandlerEinstellungen.class));
  }

  @Test
  @DisplayName("REQ-048: Nur eigene Registrierung oder nur eigene Filterkette schaltet die Prüfung nicht ab")
  void halbEigen() {
    kontext.withBean(ClientRegistrationRepository.class, AutoConfigurationTest::eigeneRegistrierung)
        .run(k -> assertThat(k).hasFailed());
    kontext.withBean(SecurityFilterChain.class, AutoConfigurationTest::eigeneKette)
        .run(k -> assertThat(k).hasFailed());
  }

  @Test
  @DisplayName("REQ-048: Sobald eine Einstellung der Library gesetzt ist, wird auch neben eigenen Beans streng geprüft")
  void eigeneBeansUndEineEinstellung() {
    kontext.withBean(ClientRegistrationRepository.class, AutoConfigurationTest::eigeneRegistrierung)
        .withBean(SecurityFilterChain.class, AutoConfigurationTest::eigeneKette)
        .withPropertyValues("token-handler.client-id=bestell-bff")
        .run(k -> assertThat(k).hasFailed().getFailure().rootCause().hasMessageContaining("token-handler.issuer"));
  }

  @Configuration(proxyBeanMethods = false)
  @ImportAutoConfiguration(TokenHandlerAutoConfiguration.class)
  static class NurLibrary {}

  @Test
  @DisplayName("REQ-048: Das Client-Secret kann aus einer eingehängten Datei kommen (configtree)")
  void secretAusDatei(@TempDir Path ordner) throws Exception {
    Files.writeString(ordner.resolve("token-handler.client-secret"), SECRET + "\n");
    try (var k = new SpringApplicationBuilder(NurLibrary.class).web(WebApplicationType.NONE).run(
        "--spring.config.import=configtree:" + ordner + "/",
        "--" + GUELTIG[0], "--" + GUELTIG[1], "--" + GUELTIG[3])) {
      assertThat(k.getBean(TokenHandlerEinstellungen.class).clientSecret()).isEqualTo(SECRET);
    }
  }

  @Test
  @DisplayName("REQ-030: Das regelmäßige Aufräumen endet mit dem Anwendungskontext")
  void aufraeumenEndet() {
    var aufraeumer = new Aufraeumer[1];
    gueltig().run(k -> {
      aufraeumer[0] = k.getBean(Aufraeumer.class);
      assertThat(aufraeumer[0].beendet()).isFalse();
    });
    assertThat(aufraeumer[0].beendet()).isTrue();
  }

  @Test
  @DisplayName("REQ-030: Eine eigene Uhr der Library gilt für die Ablaufzeiten, fremde Uhren der Anwendung nicht")
  void uhr() {
    var alt = Clock.fixed(Instant.parse("2000-01-01T00:00:00Z"), ZoneOffset.UTC);
    gueltig().withBean("tokenHandlerUhr", Clock.class, () -> alt).run(k -> {
      var sitzungen = k.getBean(Sitzungen.class);
      var kennung = sitzungen.anlegen(client(), "id", "Name");
      assertThat(sitzungen.lesen(kennung).orElseThrow().erstellt()).isEqualTo(alt.instant());
    });
    gueltig().withBean("geschaeftsUhr", Clock.class, () -> alt).run(k -> {
      var sitzungen = k.getBean(Sitzungen.class);
      var kennung = sitzungen.anlegen(client(), "id", "Name");
      assertThat(sitzungen.lesen(kennung).orElseThrow().erstellt()).isAfter(alt.instant());
    });
  }

  private static OAuth2AuthorizedClient client() {
    var registrierung = ClientRegistration.withRegistrationId("test").clientId("kunde")
        .authorizationGrantType(AuthorizationGrantType.CLIENT_CREDENTIALS)
        .tokenUri("https://login.example.com/token").build();
    return new OAuth2AuthorizedClient(registrierung, "erika",
        new OAuth2AccessToken(OAuth2AccessToken.TokenType.BEARER, "a", Instant.EPOCH, Instant.EPOCH.plusSeconds(1)));
  }

  /** Ablage der Anwendung, die jeden Zugriff mitschreibt. */
  static class TestAblage implements SitzungsAblage {
    final List<String> zugriffe = new ArrayList<>();
    private final Map<String, Sitzung> eintraege = new ConcurrentHashMap<>();

    @Override
    public void anlegen(String kennung, Sitzung sitzung) {
      zugriffe.add("anlegen");
      eintraege.put(kennung, sitzung);
    }

    @Override
    public Optional<Sitzung> lesen(String kennung) {
      zugriffe.add("lesen");
      return Optional.ofNullable(eintraege.get(kennung));
    }

    @Override
    public Optional<Sitzung> aendern(String kennung, UnaryOperator<Sitzung> aenderung) {
      zugriffe.add("aendern");
      return Optional.ofNullable(eintraege.computeIfPresent(kennung, (k, s) -> aenderung.apply(s)));
    }

    @Override
    public Optional<Sitzung> loeschen(String kennung) {
      zugriffe.add("loeschen");
      return Optional.ofNullable(eintraege.remove(kennung));
    }
  }

  @Test
  @DisplayName("REQ-047: Eine eigene Ablage der Anwendung ersetzt die mitgelieferte für alle Zugriffe")
  void eigeneAblage() {
    var eigene = new TestAblage();
    gueltig().withBean(SitzungsAblage.class, () -> eigene).run(k -> {
      assertThat(k).hasSingleBean(SitzungsAblage.class).doesNotHaveBean(SpeicherSitzungsAblage.class);
      var sitzungen = k.getBean(Sitzungen.class);
      var kennung = sitzungen.anlegen(client(), "id", "Name");
      sitzungen.lesen(kennung);
      sitzungen.aendern(kennung, s -> s);
      sitzungen.loeschen(kennung);
      assertThat(eigene.zugriffe).containsExactly("anlegen", "lesen", "aendern", "aendern", "loeschen");
    });
  }

  @Test
  @DisplayName("REQ-030: Auch mit eigener Ablage der Anwendung entscheidet die Library über den Ablauf")
  void eigeneAblageLaeuftAb() {
    var jetzt = new Instant[] {Instant.parse("2026-12-30T08:00:00Z")};
    var uhr = new Clock() {
      @Override
      public Instant instant() {
        return jetzt[0];
      }

      @Override
      public java.time.ZoneId getZone() {
        return ZoneOffset.UTC;
      }

      @Override
      public Clock withZone(java.time.ZoneId zone) {
        return this;
      }
    };
    var eigene = new TestAblage();
    gueltig().withBean(SitzungsAblage.class, () -> eigene).withBean("tokenHandlerUhr", Clock.class, () -> uhr)
        .run(k -> {
          var sitzungen = k.getBean(Sitzungen.class);
          var kennung = sitzungen.anlegen(client(), "id", "Name");
          jetzt[0] = jetzt[0].plusSeconds(30 * 60);
          assertThat(sitzungen.lesen(kennung)).isEmpty();
          assertThat(eigene.zugriffe).containsExactly("anlegen", "lesen", "aendern", "loeschen");
        });
  }
}
