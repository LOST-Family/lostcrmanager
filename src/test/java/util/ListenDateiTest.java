package util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.util.List;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

/** Zurücklesen der League-Trophy-Listen (Format aus leaguetrophylist.formatPlayerLine). */
class ListenDateiTest {

	/** Ein Eintrag genau wie formatPlayerLine ihn schreibt (Liga 7, Discord verlinkt). */
	static String eintrag(int platz, String name, String tag, String status, String discord) {
		return eintrag(platz, name, tag, status, discord, 7, 1800, 14000, null);
	}

	static String eintrag(int platz, String name, String tag, String status, String discord, int liga, int medaillen,
			int trophaeen, String notiz) {
		String dc = "Dc:" + (discord == null ? "" : " Nick (nick) <@" + discord + ">");
		return "#" + platz + " " + String.format(
				"%s (%s) %s %s\n%s LeagueNumber: %d\n Aktuelle PathOfLegendSeason-Trophäen: %d\n Aktuelle Seasonal-Trophy-Road-Trophäen: %d\n\n",
				name, tag, "[" + status + "]" + (notiz != null ? " [MARKIERT]" : ""), dc,
				notiz != null ? " Notiz: " + notiz + "\n" : "", liga, medaillen, trophaeen);
	}

	static String liste(String... eintraege) {
		StringBuilder sb = new StringBuilder("LOST (#G02QU2LL)\n\n");
		for (String e : eintraege) {
			sb.append(e);
		}
		return sb.append("-----------------------------------------------------------\n\n").toString();
	}

	@Test
	void liestKopfUndWerte() {
		List<ListenDatei.Eintrag> l = ListenDatei.parse(liste(
				eintrag(1, "Pixel", "#Y0RYLP0Q", "Admin LOST", "326398089298444290", 1, 0, 13556, null),
				eintrag(2, "Name (mit) Klammern", "#ABC", "Vize-Anführer LOST 2", null, 6, 0, 14000, null),
				eintrag(3, "zBaumkind", "#200YL9PC8G", "Mitglied LOST", "685910819741106207", 5, 0, 14000,
						"möchte in einen Clan mit Pagalash67"),
				"#4 Ohne (#W1) [Warteschlange] Dc:\n LeagueNumber: 3\n Aktuelle PathOfLegendSeason-Trophäen: 0\n Aktuelle Seasonal-Trophy-Road-Trophäen: 9000\n\n"));
		assertEquals(4, l.size());
		ListenDatei.Eintrag a = l.get(0);
		assertEquals("Pixel", a.name());
		assertEquals("#Y0RYLP0Q", a.tag());
		assertEquals("Admin", a.rolle());
		assertEquals("LOST", a.clanName());
		assertEquals("326398089298444290", a.discordId());
		assertEquals(1, a.liga());
		assertEquals(13556, a.trophaeen());
		assertEquals("Name (mit) Klammern", l.get(1).name());
		assertEquals("LOST 2", l.get(1).clanName());
		assertNull(l.get(1).discordId());
		assertTrue(l.get(2).markiert());
		assertEquals(5, l.get(2).liga());
		assertEquals(14000, l.get(2).trophaeen());
		assertNull(l.get(3).clanName());
		assertFalse(l.get(3).markiert());
		assertEquals(9000, l.get(3).trophaeen());
	}

	/** Die echte Liste vom 07.12.2026 (Testlauf 13.12.), falls sie noch liegt. */
	@Test
	void echteListeVom7Dezember() throws Exception {
		File f = new File("/tmp/lenni-test/daten/Liste_1796631577743.txt");
		Assumptions.assumeTrue(f.isFile(), "Liste vom 07.12. nicht da");
		List<ListenDatei.Eintrag> l = ListenDatei.lies(f);
		assertEquals(93, l.size());
		assertEquals(1, l.get(0).platz());
		assertEquals("#Y0RYLP0Q", l.get(0).tag());
		for (ListenDatei.Eintrag e : l) {
			assertTrue(e.clanName() != null && e.rolle() != null, e.toString());
		}
	}
}
