package lostcrmanager;

import static org.junit.jupiter.api.Assertions.*;

import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import datawrapper.Player;
import testhilfe.CrApiAttrappe;
import testhilfe.TestDb;

/** Monats-Wins: Speichern zum Monatsanfang und Berechnung daraus. */
class MonatsWinsTest {

	static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");
	private CrApiAttrappe api;

	@BeforeEach
	void start() throws Exception {
		TestDb.leeren();
		testhilfe.JdaAttrappe.einsetzen();
		api = new CrApiAttrappe();
	}

	@AfterEach
	void stopp() {
		if (api != null) { // ohne Test-DB übersprungen, bevor die Attrappe stand
			api.close();
		}
	}

	private static void wins(String tag, String zeit, int wins) {
		TestDb.sql("INSERT INTO player_wins (player_tag, recorded_at, wins) VALUES (?, ?, ?)", tag,
				OffsetDateTime.parse(zeit), wins);
	}

	/**
	 * Vorher prüfte der stündliche Lauf nur, ob am 1./2. des Monats schon
	 * irgendein Wins-Eintrag existiert. Wurde zwischen Mitternacht und dem
	 * ersten stündlichen Lauf ein Spieler verlinkt (Ticket-Autolink, /link,
	 * Website) oder fragte /wins bzw. die Website einen Spieler ohne Daten ab,
	 * gab es genau diesen einen Eintrag – und der Monatsanfang aller anderen
	 * Spieler wurde nie gespeichert. Deren Monats-Wins standen dann den ganzen
	 * Monat auf 0 mit Warnung.
	 */
	@Test
	void einFruehVerlinkterSpielerVerhindertNichtDenMonatsanfangDerAnderen() {
		TestDb.spieler("#A", "100000000000000001", "A");
		TestDb.spieler("#B", "100000000000000002", "B");
		api.setze("/players/#A", 200, CrApiAttrappe.spielerJson("#A", "A", 50, 100));
		api.setze("/players/#B", 200, CrApiAttrappe.spielerJson("#B", "B", 50, 200));
		// 00:10 Berlin am 1.: #A wird verlinkt, dabei werden seine Wins gespeichert
		wins("#A", "2026-11-30T23:10:00Z", 100);

		Bot.checkAndSaveMonthlyWins(ZonedDateTime.of(2026, 12, 1, 0, 40, 0, 0, BERLIN));

		assertEquals(1, TestDb.zahl("SELECT count(*) FROM player_wins WHERE player_tag = '#B'"),
				"Monatsanfang von #B fehlt");
		assertEquals(1, TestDb.zahl("SELECT count(*) FROM player_wins WHERE player_tag = '#A'"),
				"#A hatte schon einen Eintrag, kein zweiter Abruf");
		assertEquals(0, api.anzahl("/players/#A"));
	}

	@Test
	void ausserhalbDesMonatsanfangsWirdNichtGespeichert() {
		TestDb.spieler("#A", "100000000000000001", "A");
		api.setze("/players/#A", 200, CrApiAttrappe.spielerJson("#A", "A", 50, 100));
		Bot.checkAndSaveMonthlyWins(ZonedDateTime.of(2026, 12, 3, 0, 40, 0, 0, BERLIN));
		assertEquals(0, TestDb.zahl("SELECT count(*) FROM player_wins"));
		assertEquals(0, api.anfragen.size());
	}

	@Test
	void alteDatenUeberEinJahrWerdenGeloescht() {
		wins("#A", "2025-12-01T10:00:00Z", 1);
		wins("#A", "2025-12-20T10:00:00Z", 2);
		Bot.checkAndSaveMonthlyWins(ZonedDateTime.of(2026, 12, 10, 12, 0, 0, 0, BERLIN));
		assertEquals(1, TestDb.zahl("SELECT count(*) FROM player_wins"));
	}

	@Test
	void winsImLaufendenMonat() {
		TestDb.spieler("#A", "100000000000000001", "A");
		api.setze("/players/#A", 200, CrApiAttrappe.spielerJson("#A", "A", 50, 150));
		ZonedDateTime start = ZonedDateTime.of(2026, 12, 1, 0, 0, 0, 0, BERLIN);
		wins("#A", "2026-11-30T23:30:00Z", 100); // 00:30 Berlin am 1.
		Player.WinsData w = new Player("#A").getMonthlyWins(2026, 12, true, start, start.plusMonths(1), BERLIN);
		assertEquals(50, w.wins);
		assertFalse(w.hasWarning);
	}

	@Test
	void winsImLaufendenMonatMitSpaetemStartWarnt() {
		TestDb.spieler("#A", "100000000000000001", "A");
		api.setze("/players/#A", 200, CrApiAttrappe.spielerJson("#A", "A", 50, 90));
		ZonedDateTime start = ZonedDateTime.of(2026, 12, 1, 0, 0, 0, 0, BERLIN);
		wins("#A", "2026-12-05T10:00:00Z", 100);
		Player.WinsData w = new Player("#A").getMonthlyWins(2026, 12, true, start, start.plusMonths(1), BERLIN);
		assertEquals(0, w.wins, "nie negativ");
		assertTrue(w.hasWarning);
	}

	@Test
	void winsEinesVergangenenMonats() {
		ZonedDateTime start = ZonedDateTime.of(2026, 11, 1, 0, 0, 0, 0, BERLIN);
		wins("#A", "2026-10-31T23:05:00Z", 1000); // 1.11. 00:05 Berlin
		wins("#A", "2026-11-30T23:05:00Z", 1300); // 1.12. 00:05 Berlin
		Player.WinsData w = new Player("#A").getMonthlyWins(2026, 11, false, start, start.plusMonths(1), BERLIN);
		assertEquals(300, w.wins);
		assertFalse(w.hasWarning);
		// ohne Endwert: 0 mit Warnung
		ZonedDateTime dez = start.plusMonths(1);
		Player.WinsData d = new Player("#A").getMonthlyWins(2026, 12, false, dez, dez.plusMonths(1), BERLIN);
		assertEquals(0, d.wins);
		assertTrue(d.hasWarning);
	}

	@Test
	void ohneDatenWirdErstGespeichert() {
		TestDb.spieler("#N", "100000000000000001", "N");
		api.setze("/players/#N", 200, CrApiAttrappe.spielerJson("#N", "N", 50, 77));
		Player.WinsData w = new Player("#N").getCurrentMonthWins();
		assertEquals(1, TestDb.zahl("SELECT count(*) FROM player_wins WHERE player_tag = '#N'"));
		assertEquals(0, w.wins);
	}

	@Test
	void speichernBeiApiFehlerSchreibtNichts() {
		api.setze("/players/#F", 500, "{}");
		new Player("#F").savePlayerWins();
		assertEquals(0, TestDb.zahl("SELECT count(*) FROM player_wins"));
	}
}
