package de.devcafe.orderapi;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Made-up, fixed orders (REQ-032, REQ-050). */
@RestController
class OrdersController {

  // The JSON field names are the contract with the client.
  record Order(@JsonProperty("nummer") String number, @JsonProperty("artikel") String item,
      @JsonProperty("menge") int quantity) {}

  private static final List<Order> ORDERS = List.of(
      new Order("B-1001", "Espressobohnen 1 kg", 2),
      new Order("B-1002", "Filterpapier", 5),
      new Order("B-1003", "Keramiktasse", 4));

  @GetMapping("/api/bestellungen")
  List<Order> orders() {
    return ORDERS;
  }

  @GetMapping("/internal/ready")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  void ready() {
    // Answers as soon as the server accepts requests.
  }
}
