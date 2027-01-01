package de.devcafe.tokenhandler.ablage;

import de.devcafe.tokenhandler.Sitzung;
import java.time.Duration;
import java.time.Instant;

/** Die beiden Grenzen einer Session (REQ-030). Entschieden wird immer auf dem Server, nie über das Cookie. */
public record Ablaufregeln(Duration inaktivitaet, Duration hoechstdauer) {

  /** Mit Erreichen einer Grenze ist die Session abgelaufen. */
  public boolean abgelaufen(Sitzung sitzung, Instant jetzt) {
    return !jetzt.isBefore(sitzung.zuletztBenutzt().plus(inaktivitaet))
        || !jetzt.isBefore(sitzung.erstellt().plus(hoechstdauer));
  }
}
