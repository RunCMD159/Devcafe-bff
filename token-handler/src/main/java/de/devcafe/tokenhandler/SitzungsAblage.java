package de.devcafe.tokenhandler;

import java.util.Optional;
import java.util.function.UnaryOperator;

/**
 * Ablage für Sessions und Tokens (ADR 0002). Eine Anwendung ersetzt die mitgelieferte Ablage im Arbeitsspeicher, indem
 * sie eine Bean dieses Typs bereitstellt (REQ-047).
 *
 * <p>Die Library erzeugt die Kennungen und entscheidet über den Ablauf (REQ-030); eine Ablage muss beides nicht können.
 * Sie sollte aber alte Einträge selbst entfernen, etwa über eine Lebensdauer von höchstens der Höchstdauer. Kennungen
 * und Inhalte gehören in kein Log.
 *
 * <p>Alle Methoden müssen gleichzeitige Aufrufe vertragen. {@link #aendern} und {@link #loeschen} sind je Kennung
 * atomar: Nach dem Löschen darf keine gleichzeitige Änderung die Session wieder anlegen. Sonst käme eine abgemeldete
 * Session durch einen parallelen Refresh zurück.
 */
public interface SitzungsAblage {

  /** Legt eine Session unter einer neuen Kennung an. */
  void anlegen(String kennung, Sitzung sitzung);

  Optional<Sitzung> lesen(String kennung);

  /**
   * Ändert eine Session, aber nur, wenn sie noch existiert.
   *
   * @param aenderung berechnet den neuen Stand. Sie liefert nie {@code null}, ruft weder die Ablage noch das Netz auf
   *     und darf mehrfach ausgeführt werden (optimistisches Sperren).
   * @return den gespeicherten Stand oder leer, wenn es die Session nicht (mehr) gibt
   */
  Optional<Sitzung> aendern(String kennung, UnaryOperator<Sitzung> aenderung);

  /**
   * Entfernt eine Session.
   *
   * @return den entfernten Stand. Der Logout widerruft genau diese Tokens; getrenntes Lesen und Löschen könnte ein
   *     dazwischen erneuertes Refresh Token verlieren (REQ-042).
   */
  Optional<Sitzung> loeschen(String kennung);
}
