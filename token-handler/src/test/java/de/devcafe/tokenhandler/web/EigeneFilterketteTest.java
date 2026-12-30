package de.devcafe.tokenhandler.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/** Die fremde Anwendung bringt eine offene Filterkette und eine großzügige CORS-Freigabe mit. */
@SpringBootTest(classes = Testanwendung.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {
        "token-handler.issuer=https://login.example.com/realms/devcafe",
        "token-handler.client-id=bestell-bff",
        "token-handler.client-secret=nur-im-test",
        "token-handler.redirect-uri=https://app.example.com/bff/callback",
        "token-handler.geschuetzte-pfade=/konto/**"})
@Import(EigeneFilterketteTest.Eigenes.class)
class EigeneFilterketteTest extends HttpTest {

  private static final String NACHBAR = "https://gegenbeispiel.example.com";

  @TestConfiguration(proxyBeanMethods = false)
  static class Eigenes implements WebMvcConfigurer {

    @Bean
    SecurityFilterChain eigeneKette(HttpSecurity http) {
      // CSRF-Token im Cookie: Springs Voreinstellung legte sonst für die Anwendung eine HttpSession an.
      return http.authorizeHttpRequests(a -> a.anyRequest().permitAll())
          .csrf(c -> c.csrfTokenRepository(new CookieCsrfTokenRepository()))
          .build();
    }

    @Bean
    CorsConfigurationSource corsConfigurationSource() {
      var alles = new CorsConfiguration();
      alles.setAllowedOrigins(List.of(NACHBAR));
      alles.setAllowedMethods(List.of("*"));
      alles.setAllowedHeaders(List.of("*"));
      alles.setAllowCredentials(true);
      var quelle = new UrlBasedCorsConfigurationSource();
      quelle.registerCorsConfiguration("/**", alles);
      return quelle;
    }

    @Override
    public void addCorsMappings(CorsRegistry registry) {
      registry.addMapping("/**").allowedOrigins(NACHBAR).allowedMethods("*").allowCredentials(true);
    }
  }

  @Test
  @DisplayName("REQ-034: Konfigurierte Pfade und /bff bleiben auch neben einer offenen Kette der Anwendung geschützt")
  void geschuetzt() throws Exception {
    var kennung = anmelden();

    for (var pfad : List.of("/konto", "/bff/user")) {
      assertThat(sende("GET", pfad, null).statusCode()).isEqualTo(401);
      assertThat(sende("GET", pfad, kennung).statusCode()).isEqualTo(403);
      assertThat(mitKopf("GET", pfad, kennung).statusCode()).isEqualTo(200);
    }
    assertThat(sende("POST", "/bff/logout", kennung).statusCode()).isEqualTo(403);
    assertThat(ziele.angekommen).hasValue(1);
  }

  @Test
  @DisplayName("REQ-034: Auch mit CORS-Freigaben der Anwendung erhält ein Preflight auf geschützte Pfade keine")
  void preflight() throws Exception {
    for (var pfad : List.of("/konto", "/bff/user", "/bff/logout")) {
      var antwort = sende("OPTIONS", pfad, null, "Origin", NACHBAR, "Access-Control-Request-Method", "POST",
          "Access-Control-Request-Headers", "x-csrf");

      assertThat(antwort.statusCode()).isEqualTo(401);
      assertThat(antwort.headers().map().keySet()).noneMatch(n -> n.toLowerCase().startsWith("access-control-"));
    }
    assertThat(ziele.angekommen).hasValue(0);
  }

  @Test
  @DisplayName("REQ-034: Außerhalb gilt die Kette der Anwendung samt CSRF-Schutz von Spring")
  void ausserhalb() throws Exception {
    assertThat(sende("GET", "/eigen", null).statusCode()).isEqualTo(200);
    // Der Header der Library ersetzt Springs Token nur auf den geschützten Pfaden.
    assertThat(mitKopf("POST", "/eigen", anmelden()).statusCode()).isIn(401, 403);
    assertThat(ziele.angekommen).hasValue(1);
  }
}
