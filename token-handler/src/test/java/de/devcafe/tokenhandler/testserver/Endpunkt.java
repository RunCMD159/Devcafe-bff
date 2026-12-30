package de.devcafe.tokenhandler.testserver;

/** Endpunkte des {@link TestIdentityServer}, die sich einzeln stören, anhalten und zählen lassen. */
public enum Endpunkt {
  DISCOVERY("/.well-known/openid-configuration"),
  SCHLUESSEL("/protocol/openid-connect/certs"),
  AUTORISIERUNG("/protocol/openid-connect/auth"),
  /** Einlösen des Codes und Refresh. */
  TOKEN("/protocol/openid-connect/token"),
  WIDERRUF("/protocol/openid-connect/revoke"),
  /** Nur Adresse für die Abmeldung; antwortet ohne Prüfung mit 200. */
  ABMELDUNG("/protocol/openid-connect/logout");

  final String pfad;

  Endpunkt(String pfad) {
    this.pfad = pfad;
  }
}
