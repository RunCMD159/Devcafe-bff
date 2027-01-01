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

/** The foreign application brings an open filter chain and a generous CORS permission. */
@SpringBootTest(classes = TestApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {
        "token-handler.issuer=https://login.example.com/realms/devcafe",
        "token-handler.client-id=bestell-bff",
        "token-handler.client-secret=test-only",
        "token-handler.redirect-uri=https://app.example.com/bff/callback",
        "token-handler.protected-paths=/account/**"})
@Import(CustomFilterChainTest.Custom.class)
class CustomFilterChainTest extends HttpTest {

  private static final String NEIGHBOR = "https://gegenbeispiel.example.com";

  @TestConfiguration(proxyBeanMethods = false)
  static class Custom implements WebMvcConfigurer {

    @Bean
    SecurityFilterChain customChain(HttpSecurity http) {
      // CSRF token in the cookie: the Spring default would otherwise create an HttpSession for the application.
      return http.authorizeHttpRequests(a -> a.anyRequest().permitAll())
          .csrf(c -> c.csrfTokenRepository(new CookieCsrfTokenRepository()))
          .build();
    }

    @Bean
    CorsConfigurationSource corsConfigurationSource() {
      var everything = new CorsConfiguration();
      everything.setAllowedOrigins(List.of(NEIGHBOR));
      everything.setAllowedMethods(List.of("*"));
      everything.setAllowedHeaders(List.of("*"));
      everything.setAllowCredentials(true);
      var source = new UrlBasedCorsConfigurationSource();
      source.registerCorsConfiguration("/**", everything);
      return source;
    }

    @Override
    public void addCorsMappings(CorsRegistry registry) {
      registry.addMapping("/**").allowedOrigins(NEIGHBOR).allowedMethods("*").allowCredentials(true);
    }
  }

  @Test
  @DisplayName("REQ-034: Configured paths and /bff stay protected even next to an open chain of the application")
  void guarded() throws Exception {
    var id = logIn();

    for (var path : List.of("/account", "/bff/user")) {
      assertThat(send("GET", path, null).statusCode()).isEqualTo(401);
      assertThat(send("GET", path, id).statusCode()).isEqualTo(403);
      assertThat(withHeader("GET", path, id).statusCode()).isEqualTo(200);
    }
    assertThat(send("POST", "/bff/logout", id).statusCode()).isEqualTo(403);
    assertThat(targets.arrived).hasValue(1);
  }

  @Test
  @DisplayName("REQ-034: Even with CORS permissions of the application a preflight to protected paths gets none")
  void preflight() throws Exception {
    for (var path : List.of("/account", "/bff/user", "/bff/logout")) {
      var response = send("OPTIONS", path, null, "Origin", NEIGHBOR, "Access-Control-Request-Method", "POST",
          "Access-Control-Request-Headers", "x-csrf");

      assertThat(response.statusCode()).isEqualTo(401);
      assertThat(response.headers().map().keySet()).noneMatch(n -> n.toLowerCase().startsWith("access-control-"));
    }
    assertThat(targets.arrived).hasValue(0);
  }

  @Test
  @DisplayName("REQ-034: Outside, the chain of the application applies including the CSRF protection of Spring")
  void outside() throws Exception {
    assertThat(send("GET", "/eigen", null).statusCode()).isEqualTo(200);
    // The header of the library replaces the Spring token only on the protected paths.
    assertThat(withHeader("POST", "/eigen", logIn()).statusCode()).isIn(401, 403);
    assertThat(targets.arrived).hasValue(1);
  }
}
