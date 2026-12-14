package util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import testhilfe.CrApiAttrappe;
import testhilfe.JdaAttrappe;
import testhilfe.TestDb;
import util.AutomatikHilfe.Gesendet;
import util.AutomatikHilfe.Mitschrift;
import util.MonatsWins.Urteil;
import util.MonatsWins.Wins;
import util.Mitgliedsverlauf.Status;

/** Monats-Wins-Automatik (Lenni 13.12.2026): Termin, Ausnahmen, Probelauf/scharf, Nachholen. */
class MonatsWinsAutomatikTest {

	static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");
	static final String C = "#G02QU2LL";
	static final String LENNI = CwKickpunkte.PING;

	// ---------- ohne Datenbank ----------

	@Test
	void terminAmLetztenTagUm235959() {
		assertEquals(ZonedDateTime.of(2026, 12, 31, 23, 59, 59, 0, BERLIN),
				MonatsWins.naechsterTermin(ZonedDateTime.of(2026, 12, 14, 16, 0, 0, 0, BERLIN)));
		assertEquals(ZonedDateTime.of(2027, 1, 31, 23, 59, 59, 0, BERLIN),
				MonatsWins.naechsterTermin(ZonedDateTime.of(2026, 12, 31, 23, 59, 59, 0, BERLIN)));
		assertEquals(ZonedDateTime.of(2027, 2, 28, 23, 59, 59, 0, BERLIN),
				MonatsWins.naechsterTermin(ZonedDateTime.of(2027, 2, 1, 0, 0, 0, 0, BERLIN)));
		// Sommerzeit: 31.03. 23:59:59 ist 21:59:59 UTC
		assertEquals(Instant.parse("2027-03-31T21:59:59Z"),
				MonatsWins.naechsterTermin(ZonedDateTime.of(2027, 3, 2, 12, 0, 0, 0, BERLIN)).toInstant());
		// in UTC übergeben, Berlin gerechnet: 31.12. 23:30 UTC ist schon der 1.1. in Berlin
		assertEquals(ZonedDateTime.of(2027, 1, 31, 23, 59, 59, 0, BERLIN),
				MonatsWins.naechsterTermin(ZonedDateTime.of(2026, 12, 31, 23, 30, 0, 0, ZoneId.of("UTC"))));
	}

	@Test
	void urteile() {
		Wins viel = new Wins(100, false), wenig = new Wins(79, false), grenze = new Wins(80, false);
		assertEquals(Urteil.FUEHRUNG, MonatsWins.urteile(true, true, Status.NEIN, wenig, 80));
		assertEquals(Urteil.ABGEMELDET, MonatsWins.urteile(false, true, Status.JA, wenig, 80));
		assertEquals(Urteil.NICHT_GANZER_MONAT, MonatsWins.urteile(false, false, Status.NEIN, wenig, 80));
		assertEquals(Urteil.MITGLIEDSCHAFT_UNBEKANNT, MonatsWins.urteile(false, false, Status.UNBEKANNT, wenig, 80));
		assertEquals(Urteil.WARNUNG, MonatsWins.urteile(false, false, Status.JA, new Wins(10, true), 80));
		assertEquals(Urteil.WARNUNG, MonatsWins.urteile(false, false, Status.JA, new Wins(null, true), 80));
		assertEquals(Urteil.KEINE_DATEN, MonatsWins.urteile(false, false, Status.JA, new Wins(null, false), 80));
		assertEquals(Urteil.KEINE_DATEN, MonatsWins.urteile(false, false, Status.JA, null, 80));
		assertEquals(Urteil.KICKPUNKT, MonatsWins.urteile(false, false, Status.JA, wenig, 80));
		assertEquals(Urteil.GENUG, MonatsWins.urteile(false, false, Status.JA, grenze, 80));
		assertEquals(Urteil.GENUG, MonatsWins.urteile(false, false, Status.JA, viel, 80));
	}

	// ---------- mit Wegwerf-DB ----------

	private CrApiAttrappe api;
	private Mitschrift post;

	void aufbauen() throws Exception {
		AutomatikHilfe.leeren();
		JdaAttrappe.einsetzen();
		api = new CrApiAttrappe();
		post = AutomatikHilfe.mitschreiben();
		TestDb.clan(C, "LOST", 1);
		TestDb.clanEinstellung(C, 9, 30);
		TestDb.sql("INSERT INTO kickpoint_reasons (name, clan_tag, amount, index) VALUES ('Monats-Wins < 80', ?, 5, 3)", C);
	}

	@AfterEach
	void stopp() {
		if (api != null) {
			api.close();
		}
		Nachricht.setzeAusgang(new Nachricht.Discord());
	}

	private void spieler(String tag, String name, String rolle, Integer apiWins) {
		TestDb.spieler(tag, "1000000000000000" + (10 + tag.hashCode() % 80 + 80) % 100, name);
		TestDb.mitglied(tag, C, rolle);
		if (apiWins != null) {
			api.setze("/players/" + tag, 200, CrApiAttrappe.spielerJson(tag, name, 50, apiWins));
		} else {
			api.setze("/players/" + tag, 500, "{}");
		}
	}

	private static void wins(String tag, ZonedDateTime zeit, int wins) {
		TestDb.sql("INSERT INTO player_wins (player_tag, recorded_at, wins) VALUES (?, ?, ?)", tag,
				zeit.toOffsetDateTime(), wins);
	}

	/** Bot-Mitgliedschaft in der Familie stündlich ab 3 h vor Monatsbeginn bis jetzt; #N erst ab dem 10. */
	private static void verlauf(YearMonth monat, List<String> immer, String ab10) {
		Instant beginn = monat.atDay(1).atStartOfDay(BERLIN).toInstant();
		Instant zehnter = monat.atDay(10).atStartOfDay(BERLIN).toInstant();
		Instant bis = Instant.now();
		for (Instant t = beginn.minus(Duration.ofHours(3)); !t.isAfter(bis); t = t.plus(Duration.ofHours(1))) {
			List<String> drin = new ArrayList<>(immer);
			if (ab10 != null && !t.isBefore(zehnter)) {
				drin.add(ab10);
			}
			Mitgliedsverlauf.sichtung(Mitgliedsverlauf.BOT, Mitgliedsverlauf.FAMILIE, t, drin);
		}
	}

	private void typischerMonat(YearMonth m) {
		ZonedDateTime erster = m.atDay(1).atTime(0, 30).atZone(BERLIN);
		spieler("#A", "Wenig", "member", 150);
		spieler("#B", "Genug", "elder", 200);
		spieler("#W", "Spaetstart", "member", 150);
		spieler("#N", "Neu", "member", 120);
		spieler("#S", "Abgemeldet", "member", 101);
		spieler("#L", "Chef", "leader", 101);
		spieler("#H", "Versteckt", "hiddencoleader", 101);
		spieler("#E", "Apifehler", "member", null);
		for (String t : List.of("#A", "#B", "#N", "#S", "#L", "#H", "#E")) {
			wins(t, erster, 100);
		}
		wins("#W", m.atDay(5).atTime(12, 0).atZone(BERLIN), 100);
		// Abmeldung 3.–6. (UTC-Wanduhr)
		TestDb.sql("INSERT INTO member_signoffs (id, player_tag, start_date, end_date, created_by_discord_id) "
				+ "VALUES (1, '#S', ?, ?, '1')", java.sql.Timestamp.valueOf(m.atDay(3).atStartOfDay()),
				java.sql.Timestamp.valueOf(m.atDay(6).atStartOfDay()));
		verlauf(m, List.of("#A", "#B", "#W", "#S", "#L", "#H", "#E"), "#N");
	}

	@Test
	void probelaufListeMitPingAnLenni() throws Exception {
		aufbauen();
		YearMonth m = YearMonth.now(BERLIN);
		typischerMonat(m);
		String text = MonatsWins.auswerten(C, m, true);
		assertTrue(text.startsWith("<@" + LENNI + "> **Monats-Wins "), text);
		assertTrue(text.contains("Probelauf"), text);
		assertTrue(text.contains("- Wenig: 50 Wins → 5 KP"), text);
		assertFalse(text.contains("- Genug"), text);
		assertTrue(text.contains("Nicht den ganzen Monat in LOST/LOST 2, kein KP: Neu"), text);
		assertTrue(text.contains("⚠️ Startdaten nicht vom Monatsanfang (wie in /wins), kein KP: Spaetstart (50)"), text);
		assertTrue(text.contains("Im Monat abgemeldet, übersprungen: Abgemeldet"), text);
		assertTrue(text.contains("Wins nicht abrufbar, kein KP: Apifehler"), text);
		assertFalse(text.contains("Chef") || text.contains("Versteckt"), text);
		assertEquals(0, TestDb.zahl("SELECT count(*) FROM kickpoints"));
		assertEquals(1, post.alle.size());
		assertEquals(Set.of(LENNI), post.alle.get(0).pings());
		assertTrue(MonatsWins.istAusgewertet(C, m));
		assertNull(MonatsWins.auswerten(C, m, true), "nur einmal je Monat");
	}

	@Test
	void scharfOhnePingSolangeNiemandAmMaximum() throws Exception {
		aufbauen();
		YearMonth m = YearMonth.now(BERLIN);
		typischerMonat(m);
		Einstellungen.setze(MonatsWins.BEREICH, "scharf", "true");
		String text = MonatsWins.auswerten(C, m, true);
		assertTrue(text.startsWith("**Monats-Wins "), text);
		assertTrue(text.contains("- Wenig: 50 Wins → 5 KP (ID "), text);
		assertEquals(1, TestDb.zahl("SELECT count(*) FROM kickpoints WHERE player_tag = '#A' AND amount = 5"));
		assertEquals(1, TestDb.zahl("SELECT count(*) FROM kickpoints"));
		for (Gesendet g : post.alle) {
			assertEquals(Set.of(), g.pings(), g.text());
		}
	}

	@Test
	void scharfAmMaximumPingtLenni() throws Exception {
		aufbauen();
		YearMonth m = YearMonth.now(BERLIN);
		typischerMonat(m);
		TestDb.sql("INSERT INTO kickpoints (id, player_tag, date, amount, description, created_by_discord_id, "
				+ "created_at, expires_at) VALUES (50, '#A', now(), 4, 'x', '1', now(), now() + interval '20 days')");
		Einstellungen.setze(MonatsWins.BEREICH, "scharf", "true");
		MonatsWins.auswerten(C, m, true);
		assertEquals(2, post.alle.size(), post.alles());
		assertEquals(Set.of(LENNI), post.alle.get(1).pings());
		assertTrue(post.alle.get(1).text().contains("bitte kicken:** Wenig (9 KP)"), post.alle.get(1).text());
	}

	@Test
	void scharfPingtNichtFuerAlteKpOderFuehrung() throws Exception {
		aufbauen();
		YearMonth m = YearMonth.now(BERLIN);
		typischerMonat(m);
		// Genug (hat diesen Monat genug Wins) und Chef stehen schon über dem Maximum: kein neuer Ping deswegen.
		TestDb.sql("INSERT INTO kickpoints (id, player_tag, date, amount, description, created_by_discord_id, "
				+ "created_at, expires_at) VALUES (60, '#B', now(), 9, 'x', '1', now(), now() + interval '20 days')");
		TestDb.sql("INSERT INTO kickpoints (id, player_tag, date, amount, description, created_by_discord_id, "
				+ "created_at, expires_at) VALUES (61, '#L', now(), 9, 'x', '1', now(), now() + interval '20 days')");
		Einstellungen.setze(MonatsWins.BEREICH, "scharf", "true");
		String text = MonatsWins.auswerten(C, m, true);
		for (Gesendet g : post.alle) {
			assertEquals(Set.of(), g.pings(), g.text());
		}
		assertTrue(text.contains("Genug (9 KP)") && !text.contains("Chef"), text);
	}

	@Test
	void apiZumTerminGestoertVergibtNichtsUndHoltNach() throws Exception {
		aufbauen();
		YearMonth m = YearMonth.now(BERLIN);
		typischerMonat(m);
		for (String t : List.of("#A", "#B", "#N", "#S")) {
			api.setze("/players/" + t, 500, "{}");
		}
		Einstellungen.setze(MonatsWins.BEREICH, "scharf", "true");
		assertNull(MonatsWins.auswerten(C, m, true));
		assertEquals(0, TestDb.zahl("SELECT count(*) FROM kickpoints"));
		assertTrue(post.alle.isEmpty(), post.alles());
		assertFalse(MonatsWins.istAusgewertet(C, m), "bleibt fürs Nachholen offen");
		assertTrue(MonatsWins.zuVieleOhneDaten(List.of(Urteil.KEINE_DATEN, Urteil.GENUG, Urteil.GENUG)));
		assertFalse(MonatsWins.zuVieleOhneDaten(List.of(Urteil.KEINE_DATEN, Urteil.GENUG, Urteil.GENUG,
				Urteil.GENUG, Urteil.KICKPUNKT)));
		assertFalse(MonatsWins.zuVieleOhneDaten(List.of()));
	}

	@Test
	void andereSchwelleUndFehlenderGrund() throws Exception {
		aufbauen();
		YearMonth m = YearMonth.now(BERLIN);
		typischerMonat(m);
		Einstellungen.setze(MonatsWins.BEREICH, "schwelle", "120");
		Einstellungen.setze(MonatsWins.BEREICH, "grund", "Gibt es nicht");
		Einstellungen.setze(MonatsWins.BEREICH, "scharf", "true");
		String text = MonatsWins.auswerten(C, m, true);
		assertTrue(text.contains("- Genug: 100 Wins – Grund „Gibt es nicht“ fehlt"), text);
		assertEquals(0, TestDb.zahl("SELECT count(*) FROM kickpoints"));
	}

	@Test
	void nachholenAusDerDatenbankGenauEinmal() throws Exception {
		aufbauen();
		YearMonth m = YearMonth.of(2026, 12);
		ZonedDateTime erster = m.atDay(1).atTime(0, 30).atZone(BERLIN);
		ZonedDateTime folge = m.plusMonths(1).atDay(1).atTime(0, 30).atZone(BERLIN);
		spieler("#A", "Wenig", "member", 999);
		spieler("#B", "Genug", "member", 999);
		wins("#A", erster, 100);
		wins("#A", folge, 160);
		wins("#B", erster, 100);
		wins("#B", folge, 300);
		verlauf(m, List.of("#A", "#B"), null);
		// am 1.1. um 00:10: noch keine Enddaten gespeichert → nicht vor dem 2. mittags
		TestDb.sql("DELETE FROM player_wins WHERE recorded_at >= ?", folge.toOffsetDateTime());
		MonatsWins.nachholen(ZonedDateTime.of(2027, 1, 1, 0, 10, 0, 0, BERLIN));
		assertTrue(post.alle.isEmpty(), post.alles());
		wins("#A", folge, 160);
		wins("#B", folge, 300);
		MonatsWins.nachholen(ZonedDateTime.of(2027, 1, 1, 1, 10, 0, 0, BERLIN));
		assertEquals(1, post.alle.size(), post.alles());
		String text = post.alle.get(0).text();
		assertTrue(text.contains("Dezember 2026") && text.contains("(nachgeholt)"), text);
		assertTrue(text.contains("- Wenig: 60 Wins → 5 KP"), text);
		assertFalse(text.contains("Genug"), text);
		MonatsWins.nachholen(ZonedDateTime.of(2027, 1, 1, 2, 10, 0, 0, BERLIN));
		assertEquals(1, post.alle.size());
		// November liegt vor der Automatik
		MonatsWins.nachholen(ZonedDateTime.of(2026, 12, 1, 2, 10, 0, 0, BERLIN));
		assertEquals(1, post.alle.size());
		// nach dem 2. nichts mehr
		MonatsWins.nachholen(ZonedDateTime.of(2027, 2, 3, 2, 10, 0, 0, BERLIN));
		assertEquals(1, post.alle.size());
		assertTrue(OffsetDateTime.now().getYear() > 2000);
	}
}
