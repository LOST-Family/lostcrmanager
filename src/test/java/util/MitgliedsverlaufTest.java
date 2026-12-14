package util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import testhilfe.CrApiAttrappe;
import testhilfe.TestDb;
import util.Mitgliedsverlauf.Status;

/** Mitgliedsverlauf gegen die Wegwerf-DB: Zeiträume aus Sichtungen und die Frage „durchgehend dabei?“. */
class MitgliedsverlaufTest {

	static final String Q = Mitgliedsverlauf.SPIEL;
	static final String G = "#G02QU2LL";
	static final Instant T0 = Instant.parse("2026-12-17T08:00:00Z");
	static final Duration L = Duration.ofHours(6);

	@BeforeEach
	void leeren() {
		AutomatikHilfe.leeren();
	}

	static Instant h(int stunden) {
		return T0.plus(Duration.ofHours(stunden));
	}

	@Test
	void durchgehendDabeiUeberMehrereSichtungen() {
		for (int i = 0; i <= 10; i++) {
			assertTrue(Mitgliedsverlauf.sichtung(Q, G, h(i), List.of("#A", "#B")));
		}
		assertEquals(Status.JA, Mitgliedsverlauf.durchgehend(Q, G, "#A", h(1), h(9), L));
		assertEquals(1, TestDb.zahl("SELECT count(*) FROM mitglied_verlauf WHERE player_tag = '#A'"));
	}

	@Test
	void spaeterBeigetretenIstNichtDurchgehend() {
		for (int i = 0; i <= 10; i++) {
			Mitgliedsverlauf.sichtung(Q, G, h(i), i < 5 ? List.of("#A") : List.of("#A", "#SPAET"));
		}
		assertEquals(Status.NEIN, Mitgliedsverlauf.durchgehend(Q, G, "#SPAET", h(1), h(9), L));
		assertEquals(Status.JA, Mitgliedsverlauf.durchgehend(Q, G, "#SPAET", h(5), h(9), L));
		assertEquals(Status.JA, Mitgliedsverlauf.durchgehend(Q, G, "#A", h(0), h(10), L));
	}

	@Test
	void austretenUndWiederkommenBrichtDenZeitraum() {
		for (int i = 0; i <= 10; i++) {
			Mitgliedsverlauf.sichtung(Q, G, h(i), i == 4 ? List.of("#B") : List.of("#A", "#B"));
		}
		assertEquals(Status.NEIN, Mitgliedsverlauf.durchgehend(Q, G, "#A", h(1), h(9), L));
		assertEquals(2, TestDb.zahl("SELECT count(*) FROM mitglied_verlauf WHERE player_tag = '#A'"));
	}

	@Test
	void lueckeOhneSichtungHaeltDenZeitraum() {
		// Bot/API vier Stunden weg: verglichen wird mit der letzten Sichtung, der Zeitraum läuft weiter.
		Mitgliedsverlauf.sichtung(Q, G, h(0), List.of("#A"));
		Mitgliedsverlauf.sichtung(Q, G, h(4), List.of("#A"));
		assertEquals(Status.JA, Mitgliedsverlauf.durchgehend(Q, G, "#A", h(0), h(4), L));
	}

	@Test
	void langeLueckeMittendrinIstUnbekannt() {
		// Bot/API 18 h weg: ein Austritt mit Wiedereintritt könnte unbemerkt sein → kein JA (Review 14.12.).
		for (int i : new int[] { 0, 1, 2, 20, 21, 22 }) {
			Mitgliedsverlauf.sichtung(Q, G, h(i), List.of("#A"));
		}
		assertEquals(Status.UNBEKANNT, Mitgliedsverlauf.durchgehend(Q, G, "#A", h(1), h(21), L));
		// die Abschnitte vor und nach der Lücke für sich sind eindeutig
		assertEquals(Status.JA, Mitgliedsverlauf.durchgehend(Q, G, "#A", h(0), h(2), L));
		assertEquals(Status.JA, Mitgliedsverlauf.durchgehend(Q, G, "#A", h(20), h(22), L));
		assertEquals(Duration.ofHours(18), Mitgliedsverlauf.groessteLuecke(Q, G, h(0), h(22)));
		// mit großzügiger Toleranz für die Mitte (Monats-Wins: 24 h) wieder JA
		assertEquals(Status.JA, Mitgliedsverlauf.durchgehend(Q, G, "#A", h(1), h(21), L, Duration.ofHours(24)));
	}

	@Test
	void ohneSichtungInDerNaeheUnbekannt() {
		Mitgliedsverlauf.sichtung(Q, G, h(0), List.of("#A"));
		Mitgliedsverlauf.sichtung(Q, G, h(20), List.of("#A"));
		// von = h(10): letzte Sichtung davor h(0) liegt mehr als 6 h zurück
		assertEquals(Status.UNBEKANNT, Mitgliedsverlauf.durchgehend(Q, G, "#A", h(10), h(20), L));
		// vor der allerersten Sichtung
		assertEquals(Status.UNBEKANNT, Mitgliedsverlauf.durchgehend(Q, G, "#A", h(-1), h(20), L));
		// andere Quelle/Gruppe sieht nichts
		assertEquals(Status.UNBEKANNT, Mitgliedsverlauf.durchgehend(Q, "#GCV02LUC", "#A", h(0), h(20), L));
	}

	@Test
	void aeltereSichtungWirdVerworfen() {
		assertTrue(Mitgliedsverlauf.sichtung(Q, G, h(5), List.of("#A")));
		assertFalse(Mitgliedsverlauf.sichtung(Q, G, h(3), List.of("#X")));
		assertFalse(Mitgliedsverlauf.sichtung(Q, G, h(5), List.of("#X")));
		assertEquals(0, TestDb.zahl("SELECT count(*) FROM mitglied_verlauf WHERE player_tag = '#X'"));
	}

	@Test
	void dabeiSeit() {
		Mitgliedsverlauf.sichtung(Q, G, h(0), List.of("#A"));
		Mitgliedsverlauf.sichtung(Q, G, h(1), List.of("#A", "#B"));
		Mitgliedsverlauf.sichtung(Q, G, h(2), List.of("#B"));
		assertEquals(h(1), Mitgliedsverlauf.dabeiSeit(Q, G, "#B"));
		assertNull(Mitgliedsverlauf.dabeiSeit(Q, G, "#A"));
	}

	@Test
	void nachtragenAusListenNurEinmal(@TempDir Path ordner) throws Exception {
		TestDb.clan("#G02QU2LL", "LOST", 1);
		TestDb.clan("#GCV02LUC", "LOST 2", 2);
		TestDb.clan("warteliste", "Warteliste", 99);
		Instant jetzt = Instant.parse("2026-12-14T15:00:00Z");
		long t1 = jetzt.minus(Duration.ofHours(3)).toEpochMilli();
		long t2 = jetzt.minus(Duration.ofHours(2)).toEpochMilli();
		long t3 = jetzt.minus(Duration.ofHours(1)).toEpochMilli();
		long alt = jetzt.minus(Duration.ofDays(80)).toEpochMilli();
		Files.writeString(ordner.resolve("Liste_" + t1 + ".txt"), ListenDateiTest.liste(
				ListenDateiTest.eintrag(1, "A", "#A", "Mitglied LOST", null),
				ListenDateiTest.eintrag(2, "W", "#W", "Mitglied Warteliste", null)));
		// #A wechselt nach LOST 2: zählt für die Familie weiter durchgehend
		Files.writeString(ordner.resolve("Liste_" + t2 + ".txt"), ListenDateiTest.liste(
				ListenDateiTest.eintrag(1, "A", "#A", "Mitglied LOST 2", null)));
		Files.writeString(ordner.resolve("Liste_" + t3 + ".txt"), ListenDateiTest.liste(
				ListenDateiTest.eintrag(1, "A", "#A", "Ältester LOST 2", null),
				ListenDateiTest.eintrag(2, "W", "#W", "Mitglied LOST", null)));
		Files.writeString(ordner.resolve("Liste_" + alt + ".txt"), ListenDateiTest.liste(
				ListenDateiTest.eintrag(1, "X", "#X", "Mitglied LOST", null)));
		Files.writeString(ordner.resolve("kaputt.txt"), "egal");

		assertEquals(3, Mitgliedsverlauf.ausListenNachtragen(ordner.toFile(), jetzt));
		assertEquals(0, Mitgliedsverlauf.ausListenNachtragen(ordner.toFile(), jetzt));
		String B = Mitgliedsverlauf.BOT, F = Mitgliedsverlauf.FAMILIE;
		assertEquals(Status.JA, Mitgliedsverlauf.durchgehend(B, F, "#A", Instant.ofEpochMilli(t1),
				Instant.ofEpochMilli(t3), L));
		assertEquals(Status.NEIN, Mitgliedsverlauf.durchgehend(B, F, "#W", Instant.ofEpochMilli(t1),
				Instant.ofEpochMilli(t3), L));
		assertEquals(0, TestDb.zahl("SELECT count(*) FROM mitglied_verlauf WHERE player_tag IN ('#X', '#W') "
				+ "AND von < '2026-12-14T13:30:00Z'"));
	}

	@Test
	void pruefeSiehtSpielUndBot(@TempDir Path ordner) throws Exception {
		TestDb.clan("#G02QU2LL", "LOST", 1);
		TestDb.clan("#GCV02LUC", "LOST 2", 2);
		TestDb.mitglied("#A", "#G02QU2LL", "member");
		TestDb.mitglied("#B", "#GCV02LUC", "member");
		TestDb.mitglied("#W", "warteliste", "member");
		Mitgliedsverlauf.nachgetragen = false;
		try (CrApiAttrappe api = new CrApiAttrappe()) {
			api.setze("/clans/#G02QU2LL/members", 200, "{\"items\":[{\"tag\":\"#A\"},{\"tag\":\"#Z\"}]}");
			api.setze("/clans/#GCV02LUC/members", 503, "{}");
			Mitgliedsverlauf.pruefe(ordner.toFile());
		}
		assertEquals(2, TestDb.zahl("SELECT count(*) FROM mitglied_verlauf WHERE quelle = 'spiel' AND gruppe = '#G02QU2LL'"));
		// LOST 2 nicht erreichbar: keine Sichtung, statt alle als ausgetreten zu führen
		assertEquals(0, TestDb.zahl("SELECT count(*) FROM mitglied_sichtung WHERE gruppe = '#GCV02LUC'"));
		assertEquals(2, TestDb.zahl("SELECT count(*) FROM mitglied_verlauf WHERE quelle = 'bot' AND gruppe = 'familie'"));
		assertEquals(0, TestDb.zahl("SELECT count(*) FROM mitglied_verlauf WHERE player_tag = '#W'"));
		assertTrue(new File(ordner.toFile(), ".").exists());
	}
}
