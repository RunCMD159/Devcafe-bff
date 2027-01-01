package de.devcafe.tokenhandler.web;

import com.fasterxml.jackson.annotation.JsonProperty;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** {@code GET /bff/user}: only the display name, no id and no claims from tokens (REQ-031). */
@RestController
public class UserController {

  // The JSON field name is the contract with the client.
  record User(@JsonProperty("anzeigename") String displayName) {}

  @GetMapping("/bff/user")
  User user(SessionAuthentication authentication) {
    return new User(authentication.session().displayName());
  }
}
