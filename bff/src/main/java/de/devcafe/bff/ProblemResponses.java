package de.devcafe.bff;

import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;

/** Error responses according to RFC 9457: only status and a short description, never values from the request or internals. */
final class ProblemResponses {

  private ProblemResponses() {}

  static void problem(HttpServletResponse response, int status, String title) throws IOException {
    response.setStatus(status);
    response.setContentType("application/problem+json");
    response.getWriter().write("{\"title\":\"" + title + "\",\"status\":" + status + "}");
  }
}
