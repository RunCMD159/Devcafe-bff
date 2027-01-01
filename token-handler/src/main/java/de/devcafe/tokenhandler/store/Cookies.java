package de.devcafe.tokenhandler.store;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.time.Duration;
import java.util.Optional;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.web.util.WebUtils;

/** The two cookies of the library. They contain only a random id, never a token (REQ-028). */
public final class Cookies {

  public static final String SESSION = "__Host-session";
  public static final String LOGIN = "__Host-login";

  // Without Max-Age: the cookie ends with the browser; only the server checks the deadlines (REQ-030).
  public static void setSession(HttpServletResponse response, String id) {
    set(response, cookie(SESSION, id));
  }

  public static void deleteSession(HttpServletResponse response) {
    set(response, cookie(SESSION, "").maxAge(Duration.ZERO));
  }

  public static void setLogin(HttpServletResponse response, String id, Duration validity) {
    set(response, cookie(LOGIN, id).maxAge(validity));
  }

  public static void deleteLogin(HttpServletResponse response) {
    set(response, cookie(LOGIN, "").maxAge(Duration.ZERO));
  }

  public static Optional<String> session(HttpServletRequest request) {
    return value(request, SESSION);
  }

  public static Optional<String> login(HttpServletRequest request) {
    return value(request, LOGIN);
  }

  private static ResponseCookie.ResponseCookieBuilder cookie(String name, String value) {
    // HttpOnly: not readable by JavaScript. The __Host- prefix requires Secure, Path=/ and no Domain; this way not even
    // a neighbouring subdomain can plant the cookie. Strict: no foreign site sends it along; login.example.com and
    // app.example.com are the same site (ADR 0003).
    return ResponseCookie.from(name, value).httpOnly(true).secure(true).sameSite("Strict").path("/");
  }

  private static void set(HttpServletResponse response, ResponseCookie.ResponseCookieBuilder cookie) {
    response.addHeader(HttpHeaders.SET_COOKIE, cookie.build().toString());
  }

  private static Optional<String> value(HttpServletRequest request, String name) {
    return Optional.ofNullable(WebUtils.getCookie(request, name)).map(c -> c.getValue());
  }

  private Cookies() {}
}
