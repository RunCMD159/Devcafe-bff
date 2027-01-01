package de.devcafe.tokenhandler.web;

import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;

/**
 * Error responses according to RFC 9457: only status and a short description, never values from the request or
 * internals.
 */
public final class ProblemResponses {

  /** Writes nothing any more if the response has already been committed. */
  public static void problem(HttpServletResponse response, HttpStatus status) throws IOException {
    if (response.isCommitted()) {
      return;
    }
    // What the application has already written into the buffer does not belong to the error response.
    response.resetBuffer();
    response.setStatus(status.value());
    response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
    var content = "{\"title\":\"" + status.getReasonPhrase() + "\",\"status\":" + status.value() + "}";
    PrintWriter writer;
    try {
      writer = response.getWriter();
    } catch (IllegalStateException e) {
      // The application has already opened the stream. The character set is then stated in the Content-Type like with
      // the writer.
      response.setCharacterEncoding(response.getCharacterEncoding());
      response.getOutputStream().write(content.getBytes(StandardCharsets.US_ASCII));
      return;
    }
    writer.write(content);
  }

  private ProblemResponses() {}
}
