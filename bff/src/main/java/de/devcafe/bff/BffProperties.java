package de.devcafe.bff;

import java.net.URI;
import java.util.Set;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Properties of the BFF; login and session are configured under {@code token-handler}.
 *
 * @param orderApi base address of the order API, the only target that ever receives an access token (REQ-035). The
 * code accepts plain HTTP for any host and does not check where it points. Over HTTP the token travels unencrypted:
 * the operator is responsible for using HTTPS everywhere except in a closed network such as the internal demo network.
 */
@ConfigurationProperties("bff")
record BffProperties(URI orderApi) {

  BffProperties {
    // Without a fixed host the target could depend on the request. The message does not repeat the value.
    if (orderApi == null || orderApi.getHost() == null || !Set.of("http", "https").contains(orderApi.getScheme())) {
      throw new IllegalStateException("bff.order-api must be an absolute http or https address.");
    }
  }
}
