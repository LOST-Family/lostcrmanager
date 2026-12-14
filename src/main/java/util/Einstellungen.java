package util;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;

import datautil.Connection;
import datautil.DBUtil;

/**
 * Schalter der Automatiken (Monats-Wins, Season-Umsortierung), je Bereich und Schlüssel ein Text.
 * Gesetzt wird von Hand in der Datenbank (Skript ~/lost/werkzeug/cr-automatik.sh), der Bot liest
 * bei jedem Lauf neu – ein Umschalten braucht keinen Neustart.
 *
 * Die CW-Kickpunkte haben ihre eigene, ältere Tabelle cw_kp_einstellungen.
 */
public final class Einstellungen {

	private Einstellungen() {
	}

	public static void tabelleAnlegen() {
		DBUtil.executeUpdate("CREATE TABLE IF NOT EXISTS automatik_einstellungen (bereich TEXT NOT NULL, "
				+ "schluessel TEXT NOT NULL, wert TEXT, PRIMARY KEY (bereich, schluessel))");
	}

	/** Wert oder vorgabe, wenn nicht gesetzt (oder die Datenbank nicht antwortet). */
	public static String text(String bereich, String schluessel, String vorgabe) {
		String sql = "SELECT wert FROM automatik_einstellungen WHERE bereich = ? AND schluessel = ?";
		try (PreparedStatement ps = Connection.getConnection().prepareStatement(sql)) {
			ps.setString(1, bereich);
			ps.setString(2, schluessel);
			try (ResultSet rs = ps.executeQuery()) {
				if (rs.next() && rs.getString(1) != null) {
					return rs.getString(1).trim();
				}
			}
		} catch (SQLException e) {
			System.err.println("Einstellung " + bereich + "/" + schluessel + " nicht lesbar: " + e.getMessage());
		}
		return vorgabe;
	}

	/** Nur genau „true“ (ohne Groß/Klein) schaltet ein – ein Tippfehler lässt eine Automatik aus. */
	public static boolean an(String bereich, String schluessel, boolean vorgabe) {
		String w = text(bereich, schluessel, null);
		if (w == null) {
			return vorgabe;
		}
		return "true".equalsIgnoreCase(w);
	}

	public static int zahl(String bereich, String schluessel, int vorgabe) {
		String w = text(bereich, schluessel, null);
		if (w == null) {
			return vorgabe;
		}
		try {
			return Integer.parseInt(w);
		} catch (NumberFormatException e) {
			System.err.println("Einstellung " + bereich + "/" + schluessel + " ist keine Zahl: " + w);
			return vorgabe;
		}
	}

	/** Setzt den Wert; false, wenn das Schreiben scheiterte. */
	public static boolean setze(String bereich, String schluessel, String wert) {
		return DBUtil.executeUpdateZaehle(
				"INSERT INTO automatik_einstellungen (bereich, schluessel, wert) VALUES (?, ?, ?) "
						+ "ON CONFLICT (bereich, schluessel) DO UPDATE SET wert = EXCLUDED.wert",
				bereich, schluessel, wert) == 1;
	}

	/**
	 * Setzt nur, wenn der alte Wert noch {@code alt} ist (null = nicht gesetzt). Damit laufen zwei
	 * gleichzeitige Prüfungen nicht beide los.
	 */
	public static boolean setzeWenn(String bereich, String schluessel, String alt, String neu) {
		if (alt == null) {
			return DBUtil.executeUpdateZaehle("INSERT INTO automatik_einstellungen (bereich, schluessel, wert) "
					+ "VALUES (?, ?, ?) ON CONFLICT (bereich, schluessel) DO NOTHING", bereich, schluessel, neu) == 1;
		}
		return DBUtil.executeUpdateZaehle("UPDATE automatik_einstellungen SET wert = ? "
				+ "WHERE bereich = ? AND schluessel = ? AND wert = ?", neu, bereich, schluessel, alt) == 1;
	}
}
