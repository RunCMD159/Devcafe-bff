package de.devcafe.bff;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** Order of the checks and the allow list of targets. */
class TargetTest extends BffHttpTest {

  @Test
  @DisplayName("REQ-033: First session (401), then header (403), then target (404); nothing reaches the order API")
  void order() throws Exception {
    assertProblem(fetch("/api/bestellungen"), 401);
    assertProblem(fetch("/api/bestellungen", "X-CSRF", "1"), 401);
    assertProblem(fetch("/api/unknown"), 401);

    var session = signIn();
    assertProblem(fetch("/api/unknown", "Cookie", session), 403);
    assertProblem(fetch("/api/bestellungen", "Cookie", session), 403);
    assertProblem(fetch("/api/bestellungen", "Cookie", session, "X-CSRF", "0"), 403);
    assertProblem(fetch("/api/unknown", "Cookie", session, "X-CSRF", "1"), 404);
    assertThat(API.arrived).isEmpty();
  }

  @ParameterizedTest
  @ValueSource(strings = {"/api", "/api/", "/api/unknown", "/api/bestellungen/", "/api/bestellungen/1",
      "/api/Bestellungen", "/bff/unknown"})
  @DisplayName("REQ-035: An unknown path yields 404 and no call leaves the BFF")
  void unknownPath(String path) throws Exception {
    var session = signIn();

    var response = fetch(path, "Cookie", session, "X-CSRF", "1");

    assertThat(response.statusCode()).isEqualTo(404);
    assertThat(API.arrived).isEmpty();
  }

  @ParameterizedTest
  @ValueSource(strings = {"POST", "PUT", "PATCH", "DELETE", "HEAD", "OPTIONS"})
  @DisplayName("REQ-035: A method that is not allowed yields 404 and no call leaves the BFF")
  void otherMethod(String method) throws Exception {
    var session = signIn();

    var response = send(method, "/api/bestellungen", "Cookie", session, "X-CSRF", "1");

    assertThat(response.statusCode()).isEqualTo(404);
    assertThat(API.arrived).isEmpty();
  }

  @ParameterizedTest
  @ValueSource(strings = {"/api/%62estellungen", "/%61pi/bestellungen", "/api/bestellunge%6E", "/api/%2e%2e/bestellungen",
      "/api/%2E%2E/internal/ready", "/api/bestellungen%3F", "/api/bestellungen%3Bx", "/api/%252e%252e/bestellungen",
      "/api/bestellungen;x=1", "/api//bestellungen", "/api/x/../bestellungen", "/api/./bestellungen"})
  @DisplayName("REQ-035: A path with encoded or disguising characters yields 404 and no call leaves the BFF")
  void encodedPath(String path) throws Exception {
    var session = signIn();

    assertThat(raw("GET " + path, "Cookie: " + session, "X-CSRF: 1")).isEqualTo(404);
    assertThat(API.arrived).isEmpty();
  }

  // Deviation from REQ-035 (404): Tomcat rejects these with 400 before any filter runs. Nothing leaves the BFF.
  @ParameterizedTest
  @ValueSource(strings = {"/api%2Fbestellungen", "/api/..%2fbestellungen", "/api/%5c..%5cbestellungen",
      "/api/bestellungen%00", "/api/%zz", "/api/..\\bestellungen", "/api/%2e%2e/%2e%2e/bestellungen"})
  @DisplayName("REQ-035: Paths the server itself refuses yield 400 and no call leaves the BFF")
  void refusedByServer(String path) throws Exception {
    var session = signIn();

    assertThat(raw("GET " + path, "Cookie: " + session, "X-CSRF: 1")).isEqualTo(400);
    assertThat(API.arrived).isEmpty();
  }

  @ParameterizedTest
  @CsvSource(delimiter = '|', value = {
      "GET /api/bestellungen | Host: %s",
      "GET /api/bestellungen | X-Forwarded-Host: %s",
      "GET /api/bestellungen | Forwarded: host=%s",
      "GET /api/bestellungen?url=http://%s/api/bestellungen&host=%s | Host: app.example.com",
      "GET http://%s/api/bestellungen | Host: %s",
      "GET //%s/api/bestellungen | Host: app.example.com",
      "GET /api/http://%s/ | Host: app.example.com",
      "GET /api/bestellungen@%s | Host: app.example.com"})
  @DisplayName("REQ-035: With a foreign host in path, parameter or header the token reaches no other host")
  void foreignHost(String line, String header) throws Exception {
    var calls = new AtomicInteger();
    var foreign = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
    foreign.createContext("/", x -> {
      calls.incrementAndGet();
      x.close();
    });
    foreign.start();
    try {
      var host = "127.0.0.1:" + foreign.getAddress().getPort();
      var session = signIn();

      var status = raw(line.replace("%s", host), header.replace("%s", host), "Cookie: " + session, "X-CSRF: 1");

      assertThat(calls.get()).isZero();
      // Either the order API was called with its fixed address, or nothing at all.
      assertThat(API.arrived).hasSize(status == 200 ? 1 : 0);
    } finally {
      foreign.stop(0);
    }
  }

  @Test
  @DisplayName("REQ-034: A preflight of a foreign origin gets no CORS permission")
  void noCors() throws Exception {
    var response = send("OPTIONS", "/api/bestellungen", "Origin", "https://evil.example.com",
        "Access-Control-Request-Method", "GET", "Access-Control-Request-Headers", "x-csrf");

    assertThat(response.headers().map().keySet()).noneMatch(n -> n.toLowerCase().startsWith("access-control-"));
    assertThat(API.arrived).isEmpty();
  }

  @Test
  @DisplayName("REQ-050: The readiness path answers without session and nothing else is open")
  void readiness() throws Exception {
    assertThat(fetch("/internal/ready").statusCode()).isEqualTo(204);
    assertThat(fetch("/internal/other").statusCode()).isEqualTo(401);
    assertThat(send("POST", "/internal/ready").statusCode()).isIn(401, 403);
    assertThat(fetch("/actuator").statusCode()).isEqualTo(401);
  }

  /** Sends the request line exactly as given: the HTTP client would normalise or refuse it. */
  private int raw(String line, String... headers) throws IOException {
    try (var socket = new Socket(InetAddress.getLoopbackAddress(), port)) {
      socket.setSoTimeout(10_000);
      var request = new StringBuilder(line).append(" HTTP/1.1\r\n");
      if (java.util.Arrays.stream(headers).noneMatch(h -> h.startsWith("Host:"))) {
        request.append("Host: 127.0.0.1\r\n");
      }
      for (var header : headers) {
        request.append(header).append("\r\n");
      }
      request.append("Connection: close\r\n\r\n");
      socket.getOutputStream().write(request.toString().getBytes(StandardCharsets.ISO_8859_1));
      var status = new String(socket.getInputStream().readNBytes(12), StandardCharsets.US_ASCII);
      return Integer.parseInt(status.substring(9));
    }
  }
}
