package de.devcafe.tokenhandler.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;

import de.devcafe.tokenhandler.SessionStore;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

/** A store of the application that fails while a request is authenticated. */
@SpringBootTest(classes = TestApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestPropertySource(properties = {"token-handler.issuer=https://login.example.com/realms/devcafe",
    "token-handler.client-id=bestell-bff", "token-handler.client-secret=not-used",
    "token-handler.redirect-uri=https://app.example.com/bff/callback"})
@ExtendWith(OutputCaptureExtension.class)
class StoreFailureTest extends HttpTest {

  @MockitoSpyBean
  SessionStore disruptedStore;

  @ParameterizedTest
  @CsvSource({"read,GET,/bff/user", "read,GET,/api/bestellungen", "read,POST,/bff/logout", "update,GET,/bff/user",
      "update,GET,/api/bestellungen", "update,POST,/bff/logout"})
  @DisplayName("NFR-016: A failing store yields 503 and one warning without message and id; the cookie stays")
  void failing(String operation, String method, String path, CapturedOutput log) throws Exception {
    var id = logIn();
    var failure = new IllegalStateException("Error while " + id);
    if (operation.equals("read")) {
      doThrow(failure).when(disruptedStore).read(anyString());
    } else {
      doThrow(failure).when(disruptedStore).update(anyString(), any());
    }
    var before = log.getAll().length();

    var response = withHeader(method, path, id);

    assertThat(response.statusCode()).isEqualTo(503);
    assertThat(response.body()).isEqualTo("{\"title\":\"Service Unavailable\",\"status\":503}");
    assertThat(response.headers().firstValue("Content-Type").orElse("")).startsWith("application/problem+json");
    assertThat(response.headers().firstValue("Cache-Control")).hasValue("no-store");
    assertThat(response.headers().allValues("Set-Cookie")).isEmpty();
    assertThat(targets.arrived).hasValue(0);
    var entries = log.getAll().substring(before);
    assertThat(entries.lines().filter(z -> z.contains(" WARN ") || z.contains(" ERROR ")))
        .singleElement().asString().contains(" WARN ", "IllegalStateException");
    assertThat(entries.contains(id) || entries.contains("Error while")).isFalse();
  }
}
