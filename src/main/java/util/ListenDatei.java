package util;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Liest die stündlichen League-Trophy-Listen (CRManager_ListFiles/Liste_&lt;millis&gt;.txt, geschrieben von
 * leaguetrophylist.saveNewList) zurück. Die Reihenfolge in der Datei ist die Rangfolge von
 * /leaguetrophylist – Lenni 13.12.2026: „Reihenfolge einfach von /leaguetrophylist übernehmen“.
 *
 * Kopfzeile eines Eintrags (formatPlayerLine):
 * {@code #12 Name (#TAG) [Mitglied LOST 2] [MARKIERT] Dc: Nick (nick) <@123>}
 * danach LeagueNumber, PathOfLegendSeason-Trophäen und Seasonal-Trophy-Road-Trophäen.
 */
public final class ListenDatei {

	/** Ein Spieler aus der Liste, in Dateireihenfolge. clanName null = „[Warteschlange]“ (ohne Clan). */
	public record Eintrag(int platz, String name, String tag, String rolle, String clanName, boolean markiert,
			String discordId, int liga, int medaillen, int trophaeen) {
	}

	static final Pattern KOPF = Pattern
			.compile("^#(\\d+) (.*) \\((#[0-9A-Z]+)\\) \\[([^\\]]*)\\]( \\[MARKIERT\\])? Dc:(.*)$");
	static final Pattern ROLLE_CLAN = Pattern.compile("^(Admin|Anführer|Vize-Anführer|Ältester|Mitglied|) ?(.*)$");
	static final Pattern DISCORD = Pattern.compile("<@(\\d{15,20})>\\s*$");
	static final Pattern DATEI = Pattern.compile("Liste_(\\d+)\\.txt");

	private ListenDatei() {
	}

	public static List<Eintrag> lies(File datei) throws IOException {
		return parse(Files.readString(datei.toPath(), StandardCharsets.UTF_8));
	}

	public static List<Eintrag> parse(String text) {
		List<Eintrag> liste = new ArrayList<>();
		String[] zeilen = text.split("\r?\n");
		for (int i = 0; i < zeilen.length; i++) {
			Matcher m = KOPF.matcher(zeilen[i]);
			if (!m.matches()) {
				continue;
			}
			String status = m.group(4).trim();
			String rolle = null;
			String clan = null;
			if (!status.equals("Warteschlange")) {
				Matcher rc = ROLLE_CLAN.matcher(status);
				if (rc.matches()) {
					rolle = rc.group(1).isEmpty() ? null : rc.group(1);
					clan = rc.group(2).trim();
				}
			}
			Matcher dc = DISCORD.matcher(m.group(6));
			String discord = dc.find() ? dc.group(1) : null;
			int liga = 0;
			int medaillen = 0;
			int trophaeen = 0;
			// Die Wertzeilen folgen bis zum nächsten Kopf (eine optionale Notiz-Zeile davor).
			for (int j = i + 1; j < zeilen.length && j <= i + 6; j++) {
				if (KOPF.matcher(zeilen[j]).matches()) {
					break;
				}
				liga = wert(zeilen[j], "LeagueNumber:", liga);
				medaillen = wert(zeilen[j], "PathOfLegendSeason-Trophäen:", medaillen);
				trophaeen = wert(zeilen[j], "Seasonal-Trophy-Road-Trophäen:", trophaeen);
			}
			liste.add(new Eintrag(Integer.parseInt(m.group(1)), m.group(2), m.group(3), rolle, clan,
					m.group(5) != null, discord, liga, medaillen, trophaeen));
		}
		return liste;
	}

	private static int wert(String zeile, String schluessel, int bisher) {
		int p = zeile.indexOf(schluessel);
		if (p < 0) {
			return bisher;
		}
		try {
			return Integer.parseInt(zeile.substring(p + schluessel.length()).trim());
		} catch (NumberFormatException e) {
			return bisher;
		}
	}

	/** Alle Listen im Ordner, nach Zeitpunkt (Millis) sortiert. */
	public static TreeMap<Long, File> alle(File ordner) {
		TreeMap<Long, File> m = new TreeMap<>();
		File[] dateien = ordner.listFiles();
		if (dateien == null) {
			return m;
		}
		for (File f : dateien) {
			Matcher mm = DATEI.matcher(f.getName());
			if (mm.matches()) {
				m.put(Long.parseLong(mm.group(1)), f);
			}
		}
		return m;
	}
}
