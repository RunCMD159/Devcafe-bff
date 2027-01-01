package de.devcafe.tokenhandler;

/** Das Access Token ließ sich gerade nicht erneuern; die Session bleibt. Ohne Ursache und ohne Werte (NFR-016). */
public class AccessTokenNichtVerfuegbar extends RuntimeException {

  private static final long serialVersionUID = 1L;

  public AccessTokenNichtVerfuegbar() {
    super("Access Token gerade nicht verfügbar");
  }
}
