package de.devcafe.bff;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpResponse;
import java.time.Duration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

class OrderApiFailureTest extends BffHttpTest {

  private static final Duration LIMIT = Duration.ofSeconds(6);

  @ParameterizedTest
  @ValueSource(ints = {301, 302, 303, 307, 308, 401, 403, 404, 500, 503})
  @DisplayName("REQ-036: A redirect, 401 or other error of the order API is 502, not followed; the session remains")
  void errorStatus(int status) throws Exception {
    var session = signIn();
    API.answerStatus(status);

    var response = orders(session);

    assertBadGateway(response);
    assertThat(API.arrived).hasSize(1);
    API.reset();
    assertThat(orders(session).statusCode()).isEqualTo(200);
  }

  @ParameterizedTest
  @EnumSource(names = {"HANG", "TRICKLE", "ABORT", "TRUNCATED", "OVERSIZED"})
  @DisplayName("REQ-036: A hanging or unusable order API yields 502 after at most 6 seconds without details")
  void unusable(StubOrderApi.Mode mode) throws Exception {
    var session = signIn();
    API.answer(mode);

    var start = System.nanoTime();
    var response = orders(session);

    assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(LIMIT);
    assertBadGateway(response);
  }

  @Test
  @DisplayName("REQ-036: A stopped order API yields 502 after at most 6 seconds; the session remains")
  void stopped() throws Exception {
    var session = signIn();
    API.stop();

    var start = System.nanoTime();
    var response = orders(session);

    assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(LIMIT);
    assertBadGateway(response);
    API.reset();
    assertThat(orders(session).statusCode()).isEqualTo(200);
  }

  private void assertBadGateway(HttpResponse<String> response) {
    assertProblem(response, 502);
    assertThat(response.body()).isEqualTo("{\"title\":\"Bad Gateway\",\"status\":502}");
    var headers = response.headers().map().toString();
    assertThat(headers).doesNotContain(StubOrderApi.INTERNAL, "elsewhere", "from-the-api");
    assertThat(response.headers().allValues("Set-Cookie")).isEmpty();
    assertThat(response.headers().allValues("Cache-Control")).containsExactly("no-store");
  }
}
