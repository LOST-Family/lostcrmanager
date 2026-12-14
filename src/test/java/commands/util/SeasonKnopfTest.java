package commands.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import testhilfe.TestDb;
import util.Einstellungen;
import util.SeasonUmsortierung;

/** Wer darf den Knopf „Ausführen“ unter der Season-Vorschau drücken, und wann. */
class SeasonKnopfTest {

	static final long STUNDE = 3_600_000L;

	@Test
	void regeln() {
		long jetzt = 1_800_000_000_000L;
		assertNull(seasonsortierung.SeasonUmsortierungRegeln.knopfNochGueltig(jetzt - STUNDE, jetzt, null, "vorschau"));
		assertNull(seasonsortierung.SeasonUmsortierungRegeln.knopfNochGueltig(jetzt - 71 * STUNDE, jetzt, "123", "scharf"));
		assertTrue(seasonsortierung.SeasonUmsortierungRegeln.knopfNochGueltig(jetzt - 73 * STUNDE, jetzt, null, "vorschau")
				.contains("älter als 72 Stunden"));
		assertEquals("Diese Liste wurde schon ausgeführt.", seasonsortierung.SeasonUmsortierungRegeln
				.knopfNochGueltig(jetzt - STUNDE, jetzt, Long.toString(jetzt - STUNDE), "vorschau"));
		assertEquals("Diese Liste wurde schon ausgeführt.", seasonsortierung.SeasonUmsortierungRegeln
				.knopfNochGueltig(jetzt - STUNDE, jetzt, (jetzt - STUNDE) + ",999", "vorschau"));
		assertNull(seasonsortierung.SeasonUmsortierungRegeln.knopfNochGueltig(jetzt - STUNDE, jetzt, "999,123", "vorschau"));
		assertEquals("Die Season-Umsortierung ist ausgeschaltet.",
				seasonsortierung.SeasonUmsortierungRegeln.knopfNochGueltig(jetzt - STUNDE, jetzt, null, "aus"));
	}

	@Test
	void nurAnfuehrerUndAdmins() {
		TestDb.leeren();
		Einstellungen.tabelleAnlegen();
		TestDb.sql("TRUNCATE automatik_einstellungen");
		TestDb.clan(SeasonUmsortierung.LOST, "LOST", 1);
		TestDb.clan(SeasonUmsortierung.LOST2, "LOST 2", 2);
		TestDb.nutzer("300000000000000001", false);
		TestDb.nutzer("300000000000000002", false);
		TestDb.nutzer("300000000000000003", false);
		TestDb.nutzer("300000000000000004", true);
		TestDb.spieler("#LEN", "300000000000000001", "lenni");
		TestDb.mitglied("#LEN", SeasonUmsortierung.LOST, "leader");
		TestDb.spieler("#VIZ", "300000000000000002", "vize");
		TestDb.mitglied("#VIZ", SeasonUmsortierung.LOST, "coleader");
		TestDb.spieler("#VER", "300000000000000003", "versteckt");
		TestDb.mitglied("#VER", SeasonUmsortierung.LOST, "hiddencoleader");
		long jetzt = System.currentTimeMillis();
		assertTrue(seasonsortierung.darf("300000000000000001", jetzt - STUNDE, jetzt).contains("ausgeschaltet"),
				"ohne Schalter knopf kein Ausführen");
		Einstellungen.setze(SeasonUmsortierung.BEREICH, "knopf", "true");
		assertNull(seasonsortierung.darf("300000000000000001", jetzt - STUNDE, jetzt));
		assertNull(seasonsortierung.darf("300000000000000004", jetzt - STUNDE, jetzt));
		assertTrue(seasonsortierung.darf("300000000000000002", jetzt - STUNDE, jetzt).startsWith("Ausführen dürfen nur"));
		assertTrue(seasonsortierung.darf("300000000000000003", jetzt - STUNDE, jetzt).startsWith("Ausführen dürfen nur"));
		assertTrue(seasonsortierung.darf("300000000000000009", jetzt - STUNDE, jetzt).startsWith("Ausführen dürfen nur"));
	}
}
