package de.devcafe.tokenhandler.web;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.security.web.firewall.RequestRejectedException;
import org.springframework.security.web.firewall.RequestRejectedHandler;

/**
 * Response when the Spring Security firewall rejects a request, for example because of encoded dots, {@code ;} or
 * {@code //} in the path. It does so before any other check; such paths are not a target, hence 404 (REQ-035).
 */
public class RejectedRequest implements RequestRejectedHandler {

  private static final Logger LOG = LoggerFactory.getLogger(RejectedRequest.class);

  @Override
  public void handle(HttpServletRequest request, HttpServletResponse response, RequestRejectedException reason)
      throws IOException {
    // Without the exception: its message contains parts of the request (NFR-016).
    LOG.warn("Rejected a request with an inadmissible path or header.");
    if (!response.isCommitted()) {
      // The filter chain does not run here, so its headers are not set either (NFR-015).
      response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
      ProblemResponses.problem(response, HttpStatus.NOT_FOUND);
    }
  }
}
