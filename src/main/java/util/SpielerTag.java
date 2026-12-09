package util;

import java.util.Locale;

/**
 * Bringt einen eingegebenen Clash-Royale-Spieler-Tag in die Form, in der er in
 * der Datenbank steht: ohne Leerraum, groß geschrieben, „O“ durch „0“ ersetzt
 * (Supercell-Tags kennen kein O), mit führendem „#“.
 *
 * Reihenfolge ist wichtig: erst groß schreiben, dann O→0. Die Link-API rechnete
 * bis 09.12.2026 andersherum, ein kleines „o“ blieb dann als „O“ stehen
 * („#2pyo8“ → „#2PYO8“, Spieler nicht gefunden); /api/remove ersetzte gar nicht.
 */
public final class SpielerTag {

	private SpielerTag() {
	}

	public static String normalisiere(String eingabe) {
		if (eingabe == null) {
			return null;
		}
		String tag = eingabe.trim().toUpperCase(Locale.ROOT).replace("O", "0");
		if (!tag.startsWith("#")) {
			tag = "#" + tag;
		}
		return tag;
	}
}
