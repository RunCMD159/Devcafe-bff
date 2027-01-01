package de.devcafe.tokenhandler.config;

import de.devcafe.tokenhandler.SessionStore;
import de.devcafe.tokenhandler.store.ExpiryRules;
import de.devcafe.tokenhandler.store.Cleaner;
import de.devcafe.tokenhandler.store.PendingLogins;
import de.devcafe.tokenhandler.store.Sessions;
import de.devcafe.tokenhandler.store.InMemorySessionStore;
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
 * Auto-configuration of the library. It runs before the Spring Boot auto-configurations for OAuth2 and security, so
 * that {@link LibraryResponsible} only sees the beans of the application.
 *
 * <p>UTC applies to the expiry times. Only a bean named {@code tokenHandlerClock} replaces this clock (for tests): an
 * arbitrary, for example fixed, clock of the application would silently undermine expiry.
 */
@AutoConfiguration(beforeName = {
    "org.springframework.boot.security.oauth2.client.autoconfigure.OAuth2ClientAutoConfiguration",
    "org.springframework.boot.security.oauth2.client.autoconfigure.servlet.OAuth2ClientWebSecurityAutoConfiguration",
    "org.springframework.boot.security.autoconfigure.web.servlet.ServletWebSecurityAutoConfiguration"})
@Conditional(LibraryResponsible.class)
@EnableConfigurationProperties(TokenHandlerProperties.class)
@Import(FilterChainConfiguration.class)
public class TokenHandlerAutoConfiguration {

  private final TokenHandlerProperties properties;

  TokenHandlerAutoConfiguration(TokenHandlerProperties properties) {
    // Before any bean: nothing starts with missing or insecure values (REQ-048).
    properties.validate();
    this.properties = properties;
  }

  @Bean
  ExpiryRules expiryRules() {
    var limits = properties.session();
    return new ExpiryRules(limits.inactivity(), limits.maxDuration());
  }

  @Bean
  @ConditionalOnMissingBean(SessionStore.class)
  InMemorySessionStore sessionStore(ExpiryRules rules, @Qualifier("tokenHandlerClock") ObjectProvider<Clock> clock) {
    return new InMemorySessionStore(rules, clock(clock));
  }

  @Bean
  Sessions sessions(SessionStore store, ExpiryRules rules,
      @Qualifier("tokenHandlerClock") ObjectProvider<Clock> clock) {
    return new Sessions(store, rules, clock(clock));
  }

  @Bean
  PendingLogins pendingLogins(@Qualifier("tokenHandlerClock") ObjectProvider<Clock> clock) {
    var limits = properties.pendingLogins();
    return new PendingLogins(clock(clock), limits.validity(), limits.maxCount());
  }

  @Bean
  Cleaner cleaner(PendingLogins logins, ObjectProvider<InMemorySessionStore> memory) {
    return new Cleaner(properties.cleanupInterval(), () -> {
      logins.cleanUp();
      memory.ifAvailable(InMemorySessionStore::cleanUp);
    });
  }

  private static Clock clock(ObjectProvider<Clock> clock) {
    return clock.getIfAvailable(Clock::systemUTC);
  }
}
