package de.devcafe.tokenhandler.config;

import static org.assertj.core.api.Assertions.assertThat;

import de.devcafe.tokenhandler.Session;
import de.devcafe.tokenhandler.SessionStore;
import de.devcafe.tokenhandler.store.Cleaner;
import de.devcafe.tokenhandler.store.PendingLogins;
import de.devcafe.tokenhandler.store.Sessions;
import de.devcafe.tokenhandler.store.InMemorySessionStore;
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

  private static final String SECRET = "very-secret-secret";

  private final ApplicationContextRunner context = new ApplicationContextRunner()
      .withConfiguration(AutoConfigurations.of(TokenHandlerAutoConfiguration.class));

  private static final String[] VALID = {
      "token-handler.issuer=https://login.example.com/realms/devcafe",
      "token-handler.client-id=bestell-bff",
      "token-handler.client-secret=" + SECRET,
      "token-handler.redirect-uri=https://app.example.com/bff/callback"};

  private ApplicationContextRunner valid() {
    return context.withPropertyValues(VALID);
  }

  private static String messages(Throwable error) {
    var text = new StringWriter();
    error.printStackTrace(new PrintWriter(text));
    return text.toString();
  }

  @Test
  @DisplayName("REQ-048: The auto-configuration is registered the Spring Boot way")
  void loggedIn() {
    assertThat(ImportCandidates.load(AutoConfiguration.class, getClass().getClassLoader()).getCandidates())
        .contains(TokenHandlerAutoConfiguration.class.getName());
  }

  @Test
  @DisplayName("REQ-048: With a complete configuration the application starts with secure defaults")
  void defaults() {
    valid().run(k -> {
      assertThat(k).hasNotFailed().hasSingleBean(InMemorySessionStore.class).hasSingleBean(Sessions.class)
          .hasSingleBean(PendingLogins.class).hasSingleBean(Cleaner.class);
      var e = k.getBean(TokenHandlerProperties.class);
      assertThat(e.scopes()).containsExactly("openid", "profile");
      assertThat(e.protectedPaths()).containsExactly("/api/**");
      assertThat(e.logoutRedirectUri()).isEqualTo("https://app.example.com/");
      assertThat(e.session().inactivity()).hasMinutes(30);
      assertThat(e.session().maxDuration()).hasHours(8);
      assertThat(e.pendingLogins().validity()).hasMinutes(10);
      assertThat(e.pendingLogins().maxCount()).isEqualTo(1000);
      assertThat(e.cleanupInterval()).hasMinutes(1);
      assertThat(e.toString()).doesNotContain(SECRET);
    });
  }

  @ParameterizedTest
  @ValueSource(strings = {"issuer", "client-id", "client-secret", "redirect-uri"})
  @DisplayName("REQ-048: If a mandatory value is missing, startup aborts and names it, but no secret")
  void requiredPropertyMissing(String name) {
    var values = java.util.Arrays.stream(VALID).filter(w -> !w.startsWith("token-handler." + name + "="))
        .toArray(String[]::new);
    context.withPropertyValues(values).run(k -> {
      assertThat(k).hasFailed();
      assertThat(k.getStartupFailure()).rootCause().hasMessageContaining("token-handler." + name);
      assertThat(messages(k.getStartupFailure())).doesNotContain(SECRET);
    });
  }

  @ParameterizedTest
  @CsvSource(delimiter = '|', value = {
      "issuer|http://login.example.com/realms/devcafe",
      "issuer|login.example.com",
      "issuer|https:///realms",
      "issuer|https://user:very-secret-secret@login.example.com",
      "issuer|https://login.example.com?a=b",
      "issuer|ht tps://very-secret-secret",
      "client-id|' '",
      "client-secret|' '",
      "redirect-uri|http://app.example.com/bff/callback",
      "redirect-uri|https://app.example.com/elsewhere",
      "redirect-uri|https://app.example.com/bff/callback?x=1",
      "logout-redirect-uri|http://app.example.com/",
      "scopes|profile",
      "protected-paths|''",
      "protected-paths|api/**",
      "session.inactivity|0s",
      "session.inactivity|31m",
      "session.max-duration|9h",
      "session.max-duration|-1h",
      "pending-logins.validity|11m",
      "pending-logins.max-count|0",
      "cleanup-interval|0s",
      "cleanup-interval|1h"})
  @DisplayName("REQ-048: An insecure or unusable value aborts startup and names only the property")
  void insecure(String name, String value) {
    valid().withPropertyValues("token-handler." + name + "=" + value).run(k -> {
      assertThat(k).hasFailed();
      assertThat(k.getStartupFailure()).rootCause().hasMessageContaining("token-handler." + name);
      assertThat(messages(k.getStartupFailure())).doesNotContain(SECRET);
    });
  }

  @Test
  @DisplayName("REQ-048: Without any property an application with the library does not start")
  void withoutProperties() {
    context.run(k -> assertThat(k).hasFailed().getFailure().rootCause().hasMessageContaining("token-handler.issuer"));
  }

  private static ClientRegistrationRepository customRegistration() {
    return id -> null;
  }

  private static SecurityFilterChain customChain() {
    return org.mockito.Mockito.mock(SecurityFilterChain.class);
  }

  @Test
  @DisplayName("REQ-048: If an application handles login and protection itself and sets nothing, the library stays inactive")
  void applicationHandlesItself() {
    context.withBean(ClientRegistrationRepository.class, AutoConfigurationTest::customRegistration)
        .withBean(SecurityFilterChain.class, AutoConfigurationTest::customChain)
        .run(k -> assertThat(k).hasNotFailed().doesNotHaveBean(SessionStore.class)
            .doesNotHaveBean(TokenHandlerProperties.class));
  }

  @Test
  @DisplayName("REQ-048: Only an own registration or only an own filter chain does not switch off the check")
  void partlyCustom() {
    context.withBean(ClientRegistrationRepository.class, AutoConfigurationTest::customRegistration)
        .run(k -> assertThat(k).hasFailed());
    context.withBean(SecurityFilterChain.class, AutoConfigurationTest::customChain)
        .run(k -> assertThat(k).hasFailed());
  }

  @Test
  @DisplayName("REQ-048: As soon as a property of the library is set, checking is strict even alongside own beans")
  void customBeansAndOneProperty() {
    context.withBean(ClientRegistrationRepository.class, AutoConfigurationTest::customRegistration)
        .withBean(SecurityFilterChain.class, AutoConfigurationTest::customChain)
        .withPropertyValues("token-handler.client-id=bestell-bff")
        .run(k -> assertThat(k).hasFailed().getFailure().rootCause().hasMessageContaining("token-handler.issuer"));
  }

  @Configuration(proxyBeanMethods = false)
  @ImportAutoConfiguration(TokenHandlerAutoConfiguration.class)
  static class LibraryOnly {}

  @Test
  @DisplayName("REQ-048: The client secret can come from a mounted file (configtree)")
  void secretFromFile(@TempDir Path directory) throws Exception {
    Files.writeString(directory.resolve("token-handler.client-secret"), SECRET + "\n");
    try (var k = new SpringApplicationBuilder(LibraryOnly.class).web(WebApplicationType.NONE).run(
        "--spring.config.import=configtree:" + directory + "/",
        "--" + VALID[0], "--" + VALID[1], "--" + VALID[3])) {
      assertThat(k.getBean(TokenHandlerProperties.class).clientSecret()).isEqualTo(SECRET);
    }
  }

  @Test
  @DisplayName("REQ-030: The regular cleanup ends with the application context")
  void cleanupEnds() {
    var cleaner = new Cleaner[1];
    valid().run(k -> {
      cleaner[0] = k.getBean(Cleaner.class);
      assertThat(cleaner[0].ended()).isFalse();
    });
    assertThat(cleaner[0].ended()).isTrue();
  }

  @Test
  @DisplayName("REQ-030: An own clock of the library applies to the expiry times, foreign clocks of the application do not")
  void clock() {
    var old = Clock.fixed(Instant.parse("2000-01-01T00:00:00Z"), ZoneOffset.UTC);
    valid().withBean("tokenHandlerClock", Clock.class, () -> old).run(k -> {
      var sessions = k.getBean(Sessions.class);
      var id = sessions.create(client(), "id", "Name");
      assertThat(sessions.read(id).orElseThrow().createdAt()).isEqualTo(old.instant());
    });
    valid().withBean("businessClock", Clock.class, () -> old).run(k -> {
      var sessions = k.getBean(Sessions.class);
      var id = sessions.create(client(), "id", "Name");
      assertThat(sessions.read(id).orElseThrow().createdAt()).isAfter(old.instant());
    });
  }

  private static OAuth2AuthorizedClient client() {
    var registration = ClientRegistration.withRegistrationId("test").clientId("customer")
        .authorizationGrantType(AuthorizationGrantType.CLIENT_CREDENTIALS)
        .tokenUri("https://login.example.com/token").build();
    return new OAuth2AuthorizedClient(registration, "erika",
        new OAuth2AccessToken(OAuth2AccessToken.TokenType.BEARER, "a", Instant.EPOCH, Instant.EPOCH.plusSeconds(1)));
  }

  /** Store of the application that records every access. */
  static class TestStore implements SessionStore {
    final List<String> accesses = new ArrayList<>();
    private final Map<String, Session> entries = new ConcurrentHashMap<>();

    @Override
    public void create(String id, Session session) {
      accesses.add("create");
      entries.put(id, session);
    }

    @Override
    public Optional<Session> read(String id) {
      accesses.add("read");
      return Optional.ofNullable(entries.get(id));
    }

    @Override
    public Optional<Session> update(String id, UnaryOperator<Session> change) {
      accesses.add("update");
      return Optional.ofNullable(entries.computeIfPresent(id, (k, s) -> change.apply(s)));
    }

    @Override
    public Optional<Session> delete(String id) {
      accesses.add("delete");
      return Optional.ofNullable(entries.remove(id));
    }
  }

  @Test
  @DisplayName("REQ-047: An own store of the application replaces the supplied one for all accesses")
  void customStore() {
    var custom = new TestStore();
    valid().withBean(SessionStore.class, () -> custom).run(k -> {
      assertThat(k).hasSingleBean(SessionStore.class).doesNotHaveBean(InMemorySessionStore.class);
      var sessions = k.getBean(Sessions.class);
      var id = sessions.create(client(), "id", "Name");
      sessions.read(id);
      sessions.update(id, s -> s);
      sessions.delete(id);
      assertThat(custom.accesses).containsExactly("create", "read", "update", "update", "delete");
    });
  }

  @Test
  @DisplayName("REQ-030: Even with an own store of the application the library decides about expiry")
  void customStoreExpires() {
    var now = new Instant[] {Instant.parse("2026-12-30T08:00:00Z")};
    var clock = new Clock() {
      @Override
      public Instant instant() {
        return now[0];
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
    var custom = new TestStore();
    valid().withBean(SessionStore.class, () -> custom).withBean("tokenHandlerClock", Clock.class, () -> clock)
        .run(k -> {
          var sessions = k.getBean(Sessions.class);
          var id = sessions.create(client(), "id", "Name");
          now[0] = now[0].plusSeconds(30 * 60);
          assertThat(sessions.read(id)).isEmpty();
          assertThat(custom.accesses).containsExactly("create", "read", "update", "delete");
        });
  }
}
