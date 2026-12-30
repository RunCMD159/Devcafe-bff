package de.devcafe.tokenhandler.konfiguration;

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
 * Die Library hält sich nur in einem Fall zurück: Keine Einstellung {@code token-handler.*} ist gesetzt, und die
 * Anwendung bringt sowohl eine eigene Client-Registrierung als auch eine eigene Filterkette mit, regelt Login und
 * Schutz also selbst. In jedem anderen Fall ist sie aktiv, und fehlende Angaben brechen den Start ab (REQ-048).
 */
class LibraryZustaendig extends SpringBootCondition implements ConfigurationCondition {

  private static final Logger LOG = LoggerFactory.getLogger(LibraryZustaendig.class);

  @Override
  public ConfigurationPhase getConfigurationPhase() {
    // Erst dann sind die Beans der Anwendung bekannt.
    return ConfigurationPhase.REGISTER_BEAN;
  }

  @Override
  public ConditionOutcome getMatchOutcome(ConditionContext kontext, AnnotatedTypeMetadata metadaten) {
    var eingestellt = Binder.get(kontext.getEnvironment())
        .bind("token-handler", Bindable.mapOf(String.class, Object.class))
        .isBound();
    if (eingestellt || !hat(kontext, ClientRegistrationRepository.class) || !hat(kontext, SecurityFilterChain.class)) {
      return ConditionOutcome.match();
    }
    // Sichtbar machen: Diese Anwendung läuft ohne den Schutz der Library.
    LOG.warn("token-handler ist inaktiv: keine Einstellung gesetzt, Login und Filterkette stellt die Anwendung.");
    return ConditionOutcome.noMatch("Die Anwendung regelt Login und Schutz selbst.");
  }

  private static boolean hat(ConditionContext kontext, Class<?> typ) {
    return kontext.getBeanFactory().getBeanNamesForType(typ, true, false).length > 0;
  }
}
