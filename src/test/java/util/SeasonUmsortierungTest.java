package util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.json.JSONObject;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import commands.util.leaguetrophylist;
import testhilfe.CrApiAttrappe;
import testhilfe.JdaAttrappe;
import testhilfe.TestDb;
import util.AutomatikHilfe.Gesendet;
import util.AutomatikHilfe.Mitschrift;
import util.SeasonUmsortierung.Mitglied;
import util.SeasonUmsortierung.Person;
import util.SeasonUmsortierung.Plan;

/** Season-Umsortierung LOST/LOST 2 (Lenni 13./14.12.2026). */
class SeasonUmsortierungTest {

	static final String L1 = SeasonUmsortierung.LOST, L2 = SeasonUmsortierung.LOST2, W = SeasonUmsortierung.WARTELISTE;

	static ListenDatei.Eintrag e(String tag) {
		return new ListenDatei.Eintrag(0, "N" + tag, tag, "Mitglied", "LOST", false, null, 7, 1000, 14000);
	}

	static Mitglied m(String tag, String clan, String rolle) {
		return new Mitglied(tag, "N" + tag, clan, rolle, false, false, null, "1000000000000" + tag.substring(1));
	}

	/** n Spieler #P001.. in Listenreihenfolge, abwechselnd im Bot bei LOST/LOST 2. */
	static Map<String, Mitglied> viele(List<ListenDatei.Eintrag> liste, int n, String clanA, String clanB) {
		Map<String, Mitglied> db = new LinkedHashMap<>();
		for (int i = 1; i <= n; i++) {
			String tag = String.format("#P%03d", i);
			liste.add(e(tag));
			db.put(tag, m(tag, i % 2 == 0 ? clanA : clanB, "member"));
		}
		return db;
	}

	@Test
	void ausLost2RutschtNiemandAufDieWartelisteUndAeltesteZaehlenWieNormale() {
		List<ListenDatei.Eintrag> liste = new ArrayList<>();
		Map<String, Mitglied> db = new LinkedHashMap<>();
		// Wartelistler stehen in der Liste vorn, Bestand von LOST/LOST 2 dahinter, jeder Zweite ein Ältester
		for (int i = 1; i <= 30; i++) {
			String tag = String.format("#W%03d", i);
			liste.add(e(tag));
			db.put(tag, m(tag, W, "member"));
		}
		for (int i = 1; i <= 90; i++) {
			String tag = String.format("#B%03d", i);
			liste.add(e(tag));
			db.put(tag, m(tag, i <= 45 ? L1 : L2, i % 2 == 0 ? "elder" : "member"));
		}
		Plan p = SeasonUmsortierung.plane(liste, db, Set.of(), false);
		for (int i = 1; i <= 90; i++) {
			String soll = p.soll().get(String.format("#B%03d", i));
			assertTrue(L1.equals(soll) || L2.equals(soll), "Bestand nie auf die Warteliste: " + i + " " + soll);
		}
		// 90 Bestand füllen LOST (50) und LOST 2 (40); die Warteliste bekommt nur die 10 freien Plätze
		assertEquals(50, p.belegt().get(L1));
		assertEquals(50, p.belegt().get(L2));
		assertEquals(20, p.belegt().get(W));
		assertEquals(L2, p.soll().get("#W010"));
		assertEquals(W, p.soll().get("#W011"));
		// Ältester Nr. 50 (LOST 1.–50. der Bestandsreihe) steigt wie jeder andere ein: B046 war in LOST 2
		assertEquals(L1, p.soll().get("#B046"));
		assertEquals("elder", db.get("#B046").rolle());
	}

	@Test
	void lost2BestandBleibtAuchBeiUeberfuellungInLost2() {
		List<ListenDatei.Eintrag> liste = new ArrayList<>();
		Map<String, Mitglied> db = new LinkedHashMap<>();
		for (int i = 1; i <= 104; i++) {
			String tag = String.format("#X%03d", i);
			liste.add(e(tag));
			db.put(tag, m(tag, L2, "member"));
		}
		Plan p = SeasonUmsortierung.plane(liste, db, Set.of(), false);
		assertEquals(0, p.belegt().get(W));
		assertEquals(L2, p.soll().get("#X104"));
	}

	@Test
	void fuehrungBleibtUndZaehltDerRestDerReiheNach() {
		List<ListenDatei.Eintrag> liste = new ArrayList<>();
		Map<String, Mitglied> db = viele(liste, 110, W, W);
		db.put("#CHEF", m("#CHEF", L1, "leader"));
		db.put("#VIZE2", m("#VIZE2", L2, "coleader"));
		db.put("#ADMIN", new Mitglied("#ADMIN", "Pixel", L1, "member", true, false, null, "1"));
		liste.add(0, e("#ADMIN"));
		Plan p = SeasonUmsortierung.plane(liste, db, Set.of(), false);
		assertEquals(50, p.belegt().get(L1));
		assertEquals(50, p.belegt().get(L2));
		assertEquals(13, p.belegt().get(W)); // 110 + 3 Führung = 113, davon 100 in den Clans
		// LOST: Admin + Chef + die ersten 48
		assertEquals(L1, p.soll().get("#P048"));
		assertEquals(L2, p.soll().get("#P049"));
		assertEquals(L2, p.soll().get("#P097"));
		assertEquals(W, p.soll().get("#P098"));
		assertEquals(L1, p.soll().get("#CHEF"));
		assertEquals(L2, p.soll().get("#VIZE2"));
		assertTrue(p.fest().containsAll(List.of("#CHEF", "#VIZE2", "#ADMIN")));
		// Wechsel nur, wo Soll ≠ Bot
		for (SeasonUmsortierung.Wechsel w : p.wechsel()) {
			assertFalse(w.von().equals(w.nach()));
			assertEquals(p.soll().get(w.tag()), w.nach());
		}
		assertEquals(W, db.get("#P001").clan());
		assertTrue(p.wechsel().stream().anyMatch(w -> w.tag().equals("#P001") && w.nach().equals(L1)));
	}

	@Test
	void versteckteVizeZaehlenNurMitSchalter() {
		List<ListenDatei.Eintrag> liste = new ArrayList<>();
		Map<String, Mitglied> db = viele(liste, 60, L1, L1);
		db.put("#SHIRA", m("#SHIRA", L1, "hiddencoleader"));
		Plan ohne = SeasonUmsortierung.plane(liste, db, Set.of(), false);
		assertEquals(L1, ohne.soll().get("#P050"));
		assertEquals(L2, ohne.soll().get("#P051"));
		assertEquals(L1, ohne.soll().get("#SHIRA"));
		assertFalse(ohne.wechsel().stream().anyMatch(w -> w.tag().equals("#SHIRA")));
		Plan mit = SeasonUmsortierung.plane(liste, db, Set.of(), true);
		assertEquals(L2, mit.soll().get("#P050"));
	}

	@Test
	void ausgenommeneUndNeueBleibenNichtMehrDaWirdGemeldet() {
		List<ListenDatei.Eintrag> liste = new ArrayList<>(List.of(e("#PIKU"), e("#WEG"), e("#A"), e("#B")));
		Map<String, Mitglied> db = new LinkedHashMap<>();
		db.put("#PIKU", m("#PIKU", W, "member"));
		db.put("#A", m("#A", W, "member"));
		db.put("#B", m("#B", L1, "member"));
		db.put("#NEU", m("#NEU", L2, "member"));
		Plan p = SeasonUmsortierung.plane(liste, db, Set.of("#PIKU"), false);
		assertEquals(W, p.soll().get("#PIKU"));
		assertEquals(L1, p.soll().get("#A"));
		assertEquals(L1, p.soll().get("#B"));
		assertEquals(L2, p.soll().get("#NEU"));
		assertEquals(List.of("#WEG"), p.nichtMehrDa());
		assertEquals(List.of("#NEU"), p.neuSeitListe());
		assertEquals(List.of("#PIKU"), p.ausgenommen());
		assertEquals(1, p.wechsel().size());
		assertEquals("#A", p.wechsel().get(0).tag());
	}

	@Test
	void annahmeUndSpielWechsel() {
		List<ListenDatei.Eintrag> liste = new ArrayList<>(List.of(e("#W1"), e("#W2"), e("#X"), e("#Y")));
		Map<String, Mitglied> db = new LinkedHashMap<>();
		db.put("#W1", m("#W1", W, "member")); // im Discord → wird verschoben, muss im Spiel rein
		db.put("#W2", m("#W2", W, "member")); // nicht im Discord → Annahmeliste
		db.put("#X", m("#X", L2, "member")); // steigt auf, im Spiel noch LOST 2
		db.put("#Y", new Mitglied("#Y", "Y", L1, "member", false, false, null, null)); // ohne Discord, im Spiel richtig
		db.put("#CHEF", m("#CHEF", L1, "leader"));
		Plan p = SeasonUmsortierung.plane(liste, db, Set.of(), false);
		Map<String, String> spiel = new HashMap<>(Map.of("#X", L2, "#Y", L1, "#CHEF", L2));
		SeasonUmsortierung.Lage l = SeasonUmsortierung.lageAus(1L, liste, db, p, spiel, d -> d != null && !d.endsWith("W2"));
		assertEquals(List.of("#W2"), l.annahme().get(L1).stream().map(Person::tag).toList());
		List<Person> nachLost = l.wechselnImSpiel().get(L1);
		assertEquals(List.of("#W1", "#X"), nachLost.stream().map(Person::tag).toList());
		assertNull(l.wechselnImSpiel().get(L2));
		assertTrue(l.nichtImDiscord().contains("#Y"));
		String kurz = SeasonUmsortierung.kurzbericht(l, "Test", false, null);
		assertTrue(kurz.contains("Vorschau, nichts geändert"), kurz);
		assertTrue(kurz.contains("Aufstieg LOST 2 → LOST (1): N\\#X"), kurz);
		assertTrue(kurz.contains("Annahme auf dem Bewerbungsserver nötig: 1"), kurz);
		String datei = SeasonUmsortierung.detailDatei(l, kurz);
		assertTrue(datei.contains("== Pinglisten"), datei);
		assertTrue(datei.contains("Bitte nach LOST wechseln (2)"), datei);
	}

	@Test
	void pinglisteWieLennisNachricht() {
		String t = SeasonUmsortierung.pingListe(L2, List.of(new Person("#A", "Fabio", "213186577499684865"),
				new Person("#B", "*Stern*", "1009828215432425493"), new Person("#C", "Ohne", null)));
		assertEquals("**Bitte nach LOST 2 wechseln (3):**\n<@213186577499684865> (Fabio)\n"
				+ "<@1009828215432425493> (\\*Stern\\*)\nOhne (#C, nicht im Discord)\n", t);
		String a = SeasonUmsortierung.annahmeListe(Map.of(L2, List.of(new Person("#D", "Dap", null))));
		assertTrue(a.startsWith("<@552418496768901122> **Season-Umsortierung: bitte auf dem Bewerbungsserver annehmen**"), a);
		assertTrue(a.contains("**LOST 2 (1):**\nDap (#D)"), a);
		assertFalse(a.contains("**LOST (1)"), a);
	}

	@Test
	void seasonAusDemProfil() {
		assertEquals(YearMonth.of(2026, 12), SeasonUmsortierung.seasonAus(new JSONObject(
				"{\"leagueStatistics\":{\"previousSeason\":{\"id\":\"2026-11\"}},\"progress\":{\"seasonal-trophy-road-202612\":{}}}")));
		assertEquals(YearMonth.of(2027, 1), SeasonUmsortierung.seasonAus(new JSONObject(
				"{\"leagueStatistics\":{\"previousSeason\":{\"id\":\"2026-12\"}},\"progress\":{\"seasonal-trophy-road-202612\":{}}}")));
		assertEquals(YearMonth.of(2027, 1), SeasonUmsortierung.seasonAus(new JSONObject(
				"{\"progress\":{\"seasonal-trophy-road-202701\":{},\"AutoChess_2026_Season_12\":{}}}")));
		assertNull(SeasonUmsortierung.seasonAus(new JSONObject("{\"leagueStatistics\":{\"previousSeason\":{\"id\":\"x\"}}}")));
	}

	@Test
	void listeVorDemResetWirdGewaehlt(@TempDir Path ordner) throws Exception {
		long t = 1_800_000_000_000L;
		String hoch = ListenDateiTest.liste(ListenDateiTest.eintrag(1, "A", "#A", "Mitglied LOST", null, 7, 2000, 14000, null),
				ListenDateiTest.eintrag(2, "B", "#B", "Mitglied LOST", null, 6, 0, 14000, null));
		String tief = ListenDateiTest.liste(ListenDateiTest.eintrag(1, "A", "#A", "Mitglied LOST", null, 1, 0, 0, null),
				ListenDateiTest.eintrag(2, "B", "#B", "Mitglied LOST", null, 1, 0, 0, null));
		Files.writeString(ordner.resolve("Liste_" + (t - 7_200_000) + ".txt"), hoch);
		Files.writeString(ordner.resolve("Liste_" + (t - 3_600_000) + ".txt"), hoch);
		Files.writeString(ordner.resolve("Liste_" + t + ".txt"), tief); // schon nach dem Reset erstellt
		Files.writeString(ordner.resolve("Liste_" + (t + 3_600_000) + ".txt"), hoch);
		assertEquals(t - 3_600_000, SeasonUmsortierung.waehleListe(ordner.toFile(), t));
		assertEquals(t - 7_200_000, SeasonUmsortierung.waehleListe(ordner.toFile(), t - 7_200_000));
		assertNull(SeasonUmsortierung.waehleListe(ordner.toFile(), t - 200_000_000));
	}

	/**
	 * Gegenprobe mit echten Daten: Liste vom 07.12.2026 und Lennis Testlauf vom 13.12. (/tmp/lenni-test,
	 * auswerte.py, soll.json). Der Bot muss dieselbe Verteilung ergeben.
	 */
	@Test
	void gleicheVerteilungWieTestlaufVom13Dezember() throws Exception {
		File liste = new File("/tmp/lenni-test/daten/Liste_1796631577743.txt");
		File soll = new File("/tmp/lenni-test/soll.json");
		Assumptions.assumeTrue(liste.isFile() && soll.isFile(), "Testlauf-Dateien nicht da");
		List<ListenDatei.Eintrag> l = ListenDatei.lies(liste);
		Map<String, Mitglied> db = new LinkedHashMap<>();
		Map<String, String> tagVonName = Map.of("LOST", L1, "LOST 2", L2, "Warteliste", W);
		for (ListenDatei.Eintrag en : l) {
			String rolle = switch (en.rolle()) {
				case "Anführer" -> "leader";
				case "Vize-Anführer" -> "coleader";
				case "Ältester" -> "elder";
				default -> "member";
			};
			db.put(en.tag(), new Mitglied(en.tag(), en.name(), tagVonName.get(en.clanName()), rolle,
					"Admin".equals(en.rolle()), en.markiert(), null, en.discordId()));
		}
		Plan p = SeasonUmsortierung.plane(l, db, Set.of(), false);
		JSONObject erwartet = new JSONObject(Files.readString(soll.toPath())).getJSONObject("soll");
		// Der Testlauf vom 13.12. galt noch ohne die Regel „aus LOST 2 niemand auf die Warteliste“ (Lenni 14.12.).
		// Abweichungen sind nur dort erlaubt, wo der Testlauf einen Bestand aus LOST 2 auf die Warteliste setzte
		// oder dadurch ein Wartender nachrückte; kein LOST-2-Mitglied landet jetzt auf der Warteliste.
		int gleich = 0;
		for (String tag : erwartet.keySet()) {
			String alt = tagVonName.get(erwartet.getString(tag));
			if (L2.equals(db.get(tag).clan())) {
				assertTrue(!W.equals(p.soll().get(tag)), "LOST 2 nie auf die Warteliste: " + tag);
			}
			if (alt.equals(p.soll().get(tag))) {
				gleich++;
			}
		}
		System.out.println("Testlauf 13.12.: " + gleich + " von " + erwartet.length() + " gleich, belegt " + p.belegt());
		assertTrue(gleich >= 75, "Verteilung weicht stark vom Testlauf ab: " + gleich);
		assertTrue(p.belegt().get(L1) <= 50);
		assertTrue(p.belegt().get(L2) <= 50);
	}
	// ---------- Ende-zu-Ende mit Wegwerf-DB ----------

	private CrApiAttrappe api;
	private final List<File> angelegt = new ArrayList<>();

	@AfterEach
	void aufraeumen() {
		if (api != null) {
			api.close();
		}
		angelegt.forEach(File::delete);
		Nachricht.setzeAusgang(new Nachricht.Discord());
	}

	private long listeAnlegen(long ms, String inhalt) throws Exception {
		File ordner = new File(leaguetrophylist.getRunningJarDirectory(), "CRManager_ListFiles");
		ordner.mkdirs();
		File f = new File(ordner, "Liste_" + ms + ".txt");
		Files.writeString(f.toPath(), inhalt);
		angelegt.add(f);
		return ms;
	}

	@Test
	void ausfuehrenVerschiebtImBotUndPostetDieListen() throws Exception {
		AutomatikHilfe.leeren();
		JdaAttrappe.einsetzen(); // niemand ist auf dem Server
		Mitschrift post = AutomatikHilfe.mitschreiben();
		api = new CrApiAttrappe();
		TestDb.clan(L1, "LOST", 1);
		TestDb.clan(L2, "LOST 2", 2);
		TestDb.clan(W, "Warteliste", 99);
		String[][] leute = { { "#CHEF", L1, "leader" }, { "#A", L2, "member" }, { "#B", L1, "elder" },
				{ "#W", W, "member" }, { "#PIKU", W, "member" } };
		for (String[] s : leute) {
			TestDb.spieler(s[0], "2000000000000000" + (10 + s[0].length()), s[0].substring(1));
			TestDb.mitglied(s[0], s[1], s[2]);
		}
		StringBuilder sb = new StringBuilder();
		int i = 1;
		for (String t : List.of("#CHEF", "#A", "#W", "#PIKU", "#B")) {
			sb.append(ListenDateiTest.eintrag(i++, t.substring(1), t, "Mitglied LOST", null));
		}
		long ms = listeAnlegen(System.currentTimeMillis() - 600_000, ListenDateiTest.liste(sb.toString()));
		// Plätze knapp machen: LOST hat nur 3 frei → Chef + #A + #W; #B rutscht nach LOST 2
		Einstellungen.setze(SeasonUmsortierung.BEREICH, "ausgenommen", "#PIKU");
		api.setze("/clans/" + L1 + "/members", 200, "{\"items\":[{\"tag\":\"#CHEF\"},{\"tag\":\"#B\"}]}");
		api.setze("/clans/" + L2 + "/members", 200, "{\"items\":[{\"tag\":\"#A\"}]}");
		int vorher = SeasonUmsortierung.PLAETZE;
		assertEquals(50, vorher);
		// Mit 50 Plätzen landen alle in LOST: #A steigt auf, #W kommt (nicht im Discord) auf die Annahmeliste
		String bericht = SeasonUmsortierung.ausfuehren(ms, "Test");
		assertTrue(bericht.contains("ausgeführt"), bericht);
		assertEquals(L1, TestDb.text("SELECT clan_tag FROM clan_members WHERE player_tag = '#A'"));
		assertEquals("member", TestDb.text("SELECT clan_role FROM clan_members WHERE player_tag = '#A'"));
		assertEquals(W, TestDb.text("SELECT clan_tag FROM clan_members WHERE player_tag = '#W'"), "erst nach Annahme");
		assertEquals(W, TestDb.text("SELECT clan_tag FROM clan_members WHERE player_tag = '#PIKU'"));
		assertEquals("elder", TestDb.text("SELECT clan_role FROM clan_members WHERE player_tag = '#B'"));
		List<Gesendet> lost1 = post.in(SeasonUmsortierung.THREAD_LOST);
		assertEquals(1, lost1.size(), post.alles());
		assertTrue(lost1.get(0).text().startsWith("**Bitte nach LOST wechseln (1):**\nA (#A, nicht im Discord)"),
				lost1.get(0).text());
		assertEquals(Set.of(), lost1.get(0).pings());
		assertTrue(post.in(SeasonUmsortierung.THREAD_LOST2).isEmpty());
		List<Gesendet> annahme = post.in(SeasonUmsortierung.KANAL_ANFUEHRER);
		assertEquals(1, annahme.size());
		assertEquals(Set.of(SeasonUmsortierung.PING), annahme.get(0).pings());
		assertTrue(annahme.get(0).text().contains("W (#W)"), annahme.get(0).text());
		Gesendet bericht1 = post.in(SeasonUmsortierung.KANAL_BEFEHLE).get(0);
		assertNotNull(bericht1.datei());
		assertEquals(Set.of(), bericht1.pings());
		// genau einmal
		post.alle.clear();
		assertEquals("Diese Liste wurde schon ausgeführt.", SeasonUmsortierung.ausfuehren(ms, "nochmal"));
		assertTrue(post.alle.isEmpty());
	}

	@Test
	void seasonWechselPostetVorschauMitKnopfUndAendertNichts() throws Exception {
		AutomatikHilfe.leeren();
		JdaAttrappe.einsetzen();
		Mitschrift post = AutomatikHilfe.mitschreiben();
		api = new CrApiAttrappe();
		TestDb.clan(L1, "LOST", 1);
		TestDb.clan(L2, "LOST 2", 2);
		TestDb.spieler("#A", "200000000000000001", "A");
		TestDb.mitglied("#A", L2, "member");
		long ms = listeAnlegen(System.currentTimeMillis() - 300_000,
				ListenDateiTest.liste(ListenDateiTest.eintrag(1, "A", "#A", "Mitglied LOST 2", null)));
		api.setze("/players/#A", 200, "{\"leagueStatistics\":{\"previousSeason\":{\"id\":\"2026-11\"}}}");
		api.setze("/clans/" + L1 + "/members", 200, "{\"items\":[]}");
		api.setze("/clans/" + L2 + "/members", 200, "{\"items\":[{\"tag\":\"#A\"}]}");
		SeasonUmsortierung.pruefe();
		assertEquals("2026-12", Einstellungen.text(SeasonUmsortierung.BEREICH, "season_bekannt", null));
		SeasonUmsortierung.pruefe();
		assertTrue(post.alle.isEmpty());
		api.setze("/players/#A", 200, "{\"leagueStatistics\":{\"previousSeason\":{\"id\":\"2026-12\"}}}");
		SeasonUmsortierung.pruefe();
		assertEquals(1, post.alle.size(), post.alles());
		Gesendet g = post.alle.get(0);
		assertEquals(SeasonUmsortierung.KANAL_BEFEHLE, g.kanal());
		assertNull(g.knopf(), "Knopf erst nach Lennis Okay (Schalter knopf)");
		assertEquals(Set.of(SeasonUmsortierung.PING), g.pings());
		assertTrue(g.text().contains("Vorschau, nichts geändert") && g.text().contains("2026-12 → 2027-01"), g.text());
		assertEquals(L2, TestDb.text("SELECT clan_tag FROM clan_members WHERE player_tag = '#A'"));
		// zweite Prüfung: nichts mehr
		SeasonUmsortierung.pruefe();
		assertEquals(1, post.alle.size());
		// modus aus: beim nächsten Wechsel gar nichts
		Einstellungen.setze(SeasonUmsortierung.BEREICH, "modus", "aus");
		api.setze("/players/#A", 200, "{\"leagueStatistics\":{\"previousSeason\":{\"id\":\"2027-01\"}}}");
		SeasonUmsortierung.pruefe();
		assertEquals(1, post.alle.size());
	}

	@Test
	void modusZeileSagtNurDenKnopfZuDenEsGibt() {
		assertTrue(SeasonUmsortierung.modusZeile("vorschau", false).contains("ohne Knopf"));
		assertFalse(SeasonUmsortierung.modusZeile("vorschau", false).contains("„Ausführen“"));
		assertTrue(SeasonUmsortierung.modusZeile("vorschau", true).contains("mit Knopf"));
		assertTrue(SeasonUmsortierung.modusZeile("aus", true).contains("passiert nichts"));
		assertTrue(SeasonUmsortierung.modusZeile("SCHARF", false).contains("automatisch"));
	}
}
