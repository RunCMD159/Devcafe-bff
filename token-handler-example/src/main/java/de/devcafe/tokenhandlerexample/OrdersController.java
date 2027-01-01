package de.devcafe.tokenhandlerexample;

import de.devcafe.tokenhandler.AccessTokens;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The business code of the application. The library has checked session and CSRF header before a request arrives here,
 * because the path is below {@code /api/} (default of {@code token-handler.protected-paths}).
 */
@RestController
class OrdersController {

  private final AccessTokens tokens;

  OrdersController(AccessTokens tokens) {
    this.tokens = tokens;
  }

  @GetMapping("/api/orders")
  List<String> orders() {
    // A real application sends this token to its API. It never goes to the browser.
    tokens.validOne();
    return List.of("Coffee", "Tea");
  }
}
