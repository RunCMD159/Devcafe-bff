package de.devcafe.tokenhandler.testserver;

/** Endpoints of the {@link TestIdentityServer} that can be disrupted, paused and counted individually. */
public enum Endpoint {
  DISCOVERY("/.well-known/openid-configuration"),
  KEY("/protocol/openid-connect/certs"),
  AUTHORIZATION("/protocol/openid-connect/auth"),
  /** Redeeming the code and refresh. */
  TOKEN("/protocol/openid-connect/token"),
  REVOCATION("/protocol/openid-connect/revoke"),
  /** Only the address for logout; answers with 200 without checking. */
  LOGOUT("/protocol/openid-connect/logout");

  final String path;

  Endpoint(String path) {
    this.path = path;
  }
}
