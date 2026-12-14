package util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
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

/**
 * CW-Kickpunkte Ende-zu-Ende gegen Wegwerf-DB und API-Attrappe (Lenni 14.12.2026): nur wer alle
 * Kampftage im Clan war, Lenni nur gepingt, wenn jemand das Maximum erreicht.
 */
class CwKickpunkteAblaufTest {

	static final String C = "#G02QU2LL";
	static final String LENNI = CwKickpunkte.PING;
	private CrApiAttrappe api;
	private Mitschrift post;
	private Instant ende;

	@BeforeEach
	void start() throws Exception {
		AutomatikHilfe.leeren();
		JdaAttrappe.einsetzen();
		api = new CrApiAttrappe();
		post = AutomatikHilfe.mitschreiben();
		ende = Instant.now().minus(Duration.ofHours(1)).truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
		TestDb.clan(C, "LOST", 1);
		TestDb.clanEinstellung(C, 9, 30);
		TestDb.sql("INSERT INTO kickpoint_reasons (name, clan_tag, amount, index) VALUES (?, ?, 3, 4), (?, ?, 2, 6)",
				CwKickpunkte.GRUND_NICHT, C, CwKickpunkte.GRUND_4, C);
		spieler("#A", "100000000000000001", "Allzeit", "member");
		spieler("#B", "100000000000000002", "Spaet", "member");
		spieler("#C", "100000000000000003", "Fleissig", "member");
		spieler("#L", "100000000000000004", "Chef", "leader");
		spieler("#U", "100000000000000005", "NieImSpiel", "member");
		api.setze("/clans/" + C + "/currentriverrace", 404, "{}");
		api.setze("/clans/" + C + "/riverracelog", 200, rennlog(ende));
	}

	@AfterEach
	void stopp() {
		if (api != null) {
			api.close();
		}
		Nachricht.setzeAusgang(new Nachricht.Discord());
	}

	private static void spieler(String tag, String dc, String name, String rolle) {
		TestDb.spieler(tag, dc, name);
		TestDb.mitglied(tag, C, rolle);
	}

	static String rennlog(Instant ende) {
		String erstellt = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'.000Z'").withZone(ZoneOffset.UTC).format(ende);
		return "{\"items\":[{\"createdDate\":\"" + erstellt + "\",\"standings\":[{\"clan\":{\"tag\":\"" + C
				+ "\",\"participants\":[" + "{\"tag\":\"#A\",\"fame\":0,\"decksUsed\":0},"
				+ "{\"tag\":\"#B\",\"fame\":0,\"decksUsed\":0}," + "{\"tag\":\"#C\",\"fame\":2400,\"decksUsed\":16},"
				+ "{\"tag\":\"#L\",\"fame\":0,\"decksUsed\":0}]}}]}]}";
	}

	/** Sichtungen im Spiel-Clan stündlich ab 2 h vor Rennbeginn; #B erst ab Kampftag 3, #U nie gesehen. */
	private void verlauf() {
		Instant beginn = ende.minus(Duration.ofDays(4));
		for (Instant t = beginn.minus(Duration.ofHours(2)); !t.isAfter(ende); t = t.plus(Duration.ofHours(1))) {
			List<String> drin = new ArrayList<>(List.of("#A", "#C", "#L"));
			if (!t.isBefore(beginn.plus(Duration.ofDays(2)))) {
				drin.add("#B");
			}
			Mitgliedsverlauf.sichtung(Mitgliedsverlauf.SPIEL, C, t, drin);
		}
	}

	@Test
	void spaetBeigetretenBekommtNichtsUndLenniWirdNichtGepingt() {
		verlauf();
		CwKickpunkte.werteAus(C);
		String text = post.alles();
		assertTrue(text.contains("Probelauf"), text);
		assertTrue(text.contains("- Allzeit: nicht teilgenommen → 3 KP"), text);
		assertFalse(text.contains("- Spaet"), text);
		// Im Bot, aber im beobachteten Spiel-Clan nie gesehen: auch nicht dabei (nicht „unbekannt“).
		assertTrue(text.contains("Nicht alle Kampftage im Clan, kein KP: Spaet, NieImSpiel"), text);
		assertFalse(text.contains("nicht feststellbar"), text);
		assertFalse(text.contains("Fleissig"), text);
		assertFalse(text.contains("Chef"), text);
		assertFalse(text.contains("<@" + LENNI + ">"), "kein Ping ohne Kick: " + text);
		for (Gesendet g : post.alle) {
			assertEquals(Set.of(), g.pings());
			assertEquals(CwKickpunkte.KANAL, g.kanal());
		}
		assertEquals(0, TestDb.zahl("SELECT count(*) FROM kickpoints"));
		// genau einmal
		post.alle.clear();
		CwKickpunkte.werteAus(C);
		assertTrue(post.alle.isEmpty());
	}

	@Test
	void ohneVerlaufBeimRennbeginnVergibtNiemandEtwas() {
		CwKickpunkte.werteAus(C);
		String text = post.alles();
		assertTrue(text.contains("- niemand unter der Hürde"), text);
		assertTrue(text.contains("nicht feststellbar"), text);
		assertTrue(text.contains("Allzeit") && text.contains("Spaet"), text);
	}

	@Test
	void amMaximumPingtLenniMitDenNamen() {
		verlauf();
		// Allzeit hat schon 7 aktive KP: mit den 3 aus dem Rennen wären es 10 ≥ 9.
		TestDb.sql("INSERT INTO kickpoints (id, player_tag, date, amount, description, created_by_discord_id, "
				+ "created_at, expires_at) VALUES (1, '#A', now(), 7, 'x', '1', now(), now() + interval '20 days')");
		CwKickpunkte.werteAus(C);
		List<Gesendet> pings = post.alle.stream().filter(g -> !g.pings().isEmpty()).toList();
		assertEquals(1, pings.size(), post.alles());
		assertEquals(Set.of(LENNI), pings.get(0).pings());
		assertTrue(pings.get(0).text().contains("Allzeit (10 KP)"), pings.get(0).text());
		assertTrue(pings.get(0).text().contains("Probelauf"), pings.get(0).text());
	}

	@Test
	void scharfVergibtNurAnDieVollenTage() {
		verlauf();
		TestDb.sql("INSERT INTO cw_kp_einstellungen (schluessel, wert) VALUES ('scharf', 'true')");
		CwKickpunkte.werteAus(C);
		assertEquals(1, TestDb.zahl("SELECT count(*) FROM kickpoints"));
		assertEquals("#A", TestDb.text("SELECT player_tag FROM kickpoints"));
		assertTrue(post.alles().contains("Vergeben"), post.alles());
	}

	@Test
	void rennEndeUndKickMeldung() {
		assertEquals(Instant.parse("2026-12-14T09:47:05Z"), CwKickpunkte.rennEnde("20261214T094705.000Z"));
		assertNull(CwKickpunkte.kickMeldung("LOST", List.of(), 9, true));
		String m = CwKickpunkte.kickMeldung("LOST 2", List.of("X (9 KP)"), 9, true);
		assertTrue(m.startsWith("<@" + LENNI + "> **LOST 2: Maximum (9 KP) erreicht – bitte kicken:** X (9 KP)"), m);
	}
}
