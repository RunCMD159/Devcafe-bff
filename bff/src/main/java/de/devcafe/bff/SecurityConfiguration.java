package de.devcafe.bff;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.savedrequest.NullRequestCache;

/**
 * Login, session and CSRF header of {@code /bff/**} and {@code /api/**} come from the library token-handler. It blocks
 * every other path, so the BFF only opens its own readiness path.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(BffProperties.class)
class SecurityConfiguration {

  @Bean
  SecurityFilterChain readinessChain(HttpSecurity http) {
    return http
        // Only for the health check of the container; the gateway does not forward this path. CSRF protection stays on.
        .securityMatcher("/internal/ready")
        .authorizeHttpRequests(a -> a
            .requestMatchers(HttpMethod.GET, "/internal/ready").permitAll()
            .anyRequest().denyAll())
        // The health check has no user: nothing here may create a session, keep a request or offer a logout.
        .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
        .requestCache(r -> r.requestCache(new NullRequestCache()))
        .logout(l -> l.disable())
        .build();
  }
}
