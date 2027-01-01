package de.devcafe.tokenhandler.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionOutcome;
import org.springframework.boot.autoconfigure.condition.SpringBootCondition;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.context.annotation.ConfigurationCondition;
import org.springframework.core.type.AnnotatedTypeMetadata;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.web.SecurityFilterChain;

/**
 * The library holds back in one case only: no property {@code token-handler.*} is set, and the application brings both
 * its own client registration and its own filter chain, so it handles login and protection itself. In every other case
 * it is active, and missing values abort startup (REQ-048).
 */
class LibraryResponsible extends SpringBootCondition implements ConfigurationCondition {

  private static final Logger LOG = LoggerFactory.getLogger(LibraryResponsible.class);

  @Override
  public ConfigurationPhase getConfigurationPhase() {
    // Only then are the beans of the application known.
    return ConfigurationPhase.REGISTER_BEAN;
  }

  @Override
  public ConditionOutcome getMatchOutcome(ConditionContext context, AnnotatedTypeMetadata metadataMap) {
    var configured = Binder.get(context.getEnvironment())
        .bind("token-handler", Bindable.mapOf(String.class, Object.class))
        .isBound();
    if (configured || !has(context, ClientRegistrationRepository.class) || !has(context, SecurityFilterChain.class)) {
      return ConditionOutcome.match();
    }
    // Make it visible: this application runs without the protection of the library.
    LOG.warn("token-handler is inactive: no property set, the application provides login and filter chain.");
    return ConditionOutcome.noMatch("The application handles login and protection itself.");
  }

  private static boolean has(ConditionContext context, Class<?> type) {
    return context.getBeanFactory().getBeanNamesForType(type, true, false).length > 0;
  }
}
