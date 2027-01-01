package de.devcafe.bff;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.ArrayList;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

@ExtendWith(OutputCaptureExtension.class)
class LogTest extends BffHttpTest {

  @Test
  @DisplayName("NFR-016: Failed login, rejected header, rejected target and refresh are logged, no values are")
  void logs(CapturedOutput output) throws Exception {
    var login = begin();
    var callback = fetch(login.callback(), "Cookie", login.cookie());
    var session = pair(sets(callback, "__Host-session"));
    orders(session);
    var failed = begin();
    fetch("/bff/callback?code=secret-code&state=wrong", "Cookie", failed.cookie());
    fetch("/api/bestellungen", "Cookie", session);
    fetch("/api/secret-target?secret-parameter=1", "Cookie", session, "X-CSRF", "1");
    send("DELETE", "/api/bestellungen", "Cookie", session, "X-CSRF", "1");
    clock.ahead(Duration.ofSeconds(60));
    orders(session);
    API.answerStatus(401);
    orders(session);
    API.answer(StubOrderApi.Mode.ABORT);
    orders(session);

    var log = output.getAll();
    assertThat(log.contains("Login failed")).isTrue();
    assertThat(log.contains("without a valid X-CSRF header")).isTrue();
    assertThat(log.contains("target that is not allowed")).isTrue();
    assertThat(log.contains("Access token refreshed")).isTrue();
    assertThat(log.contains("Order API not usable")).isTrue();
    var secrets = new ArrayList<>(IDP.secretValues());
    secrets.add(value(session));
    secrets.add(value(login.cookie()));
    secrets.add(value(failed.cookie()));
    secrets.add("secret-code");
    secrets.add("secret-target");
    secrets.add("secret-parameter");
    secrets.add(StubOrderApi.INTERNAL);
    assertThat(secrets.stream().noneMatch(log::contains)).isTrue();
  }
}
