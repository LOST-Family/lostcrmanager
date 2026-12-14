package util;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;

import testhilfe.TestDb;

/** Gemeinsames für die Tests der Automatiken: leere Tabellen und mitgeschriebene Nachrichten. */
final class AutomatikHilfe {

	record Gesendet(String kanal, String text, Set<String> pings, String datei, String knopf) {
		Gesendet(String kanal, String text, Set<String> pings, String datei) {
			this(kanal, text, pings, datei, null);
		}
	}

	/** Schreibt mit, statt an Discord zu senden. */
	static final class Mitschrift implements Nachricht.Ausgang {
		final List<Gesendet> alle = new CopyOnWriteArrayList<>();

		@Override
		public void text(String kanal, String text, Set<String> pings) {
			alle.add(new Gesendet(kanal, text, pings, null));
		}

		@Override
		public void datei(String kanal, String text, String dateiname, String inhalt, Set<String> pings) {
			alle.add(new Gesendet(kanal, text, pings, inhalt));
		}

		@Override
		public void mitKnopf(String kanal, String text, String dateiname, String inhalt, Set<String> pings,
				String knopfId, String knopfText) {
			alle.add(new Gesendet(kanal, text, pings, inhalt, knopfId));
		}

		List<Gesendet> in(String kanal) {
			List<Gesendet> l = new ArrayList<>();
			for (Gesendet g : alle) {
				if (g.kanal().equals(kanal)) {
					l.add(g);
				}
			}
			return l;
		}

		String alles() {
			StringBuilder sb = new StringBuilder();
			for (Gesendet g : alle) {
				sb.append(g.text()).append("\n");
			}
			return sb.toString();
		}
	}

	private AutomatikHilfe() {
	}

	/** Leert die Grundtabellen und die der Automatiken (legt sie bei Bedarf an). */
	static void leeren() {
		TestDb.leeren();
		Einstellungen.tabelleAnlegen();
		CwKickpunkte.tabellenAnlegen();
		Mitgliedsverlauf.tabellenAnlegen();
		MonatsWins.tabellenAnlegen();
		TestDb.sql("TRUNCATE automatik_einstellungen, cw_kp_wochen, cw_kp_einstellungen, mitglied_sichtung, "
				+ "mitglied_verlauf, monatswins_auswertung");
	}

	static Mitschrift mitschreiben() {
		Mitschrift m = new Mitschrift();
		Nachricht.setzeAusgang(m);
		return m;
	}
}
