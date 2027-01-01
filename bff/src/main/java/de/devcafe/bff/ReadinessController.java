package de.devcafe.bff;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Readiness for the check of the container; not reachable from outside. */
@RestController
class ReadinessController {

  @GetMapping("/internal/ready")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  void ready() {
    // Answers as soon as the server accepts requests.
  }
}
