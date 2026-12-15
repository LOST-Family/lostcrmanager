package util;

import java.io.File;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.json.JSONObject;

import commands.util.leaguetrophylist;
import datautil.APIUtil;
import datautil.ApiResponse;
import datautil.Connection;
import datautil.DBUtil;
import lostcrmanager.Bot;
import net.dv8tion.jda.api.entities.Guild;
import net.dv8tion.jda.api.entities.Member;
import net.dv8tion.jda.api.entities.Role;

/**
 * Season-Umsortierung LOST / LOST 2 (Wunsch Lenni 13.12.2026, Pixel „jo“).
 *
 * Zum Season-Reset wird die letzte League-Trophy-Liste davor genommen; ihre Reihenfolge ist die von
 * /leaguetrophylist (Lenni 22:06). Anführer, Vize und Admins behalten ihren Clan und zählen gegen die 50
 * (Lenni 22:07). Alle anderen aus LOST, LOST 2 und der Warteliste werden der Reihe nach verteilt: LOST
 * die ersten, LOST 2 die nächsten bis je 50, der Rest Warteliste. Versteckte Vize zählen nicht (Lenni
 * 14.12. 07:11: „nicht zu beachten“, Schalter versteckte_vize_zaehlen). Wer seit der Liste neu dazukam,
 * bleibt, wo er ist. Wartende, die woanders hingehören (F2P+Pass-Warteliste), stehen in „ausgenommen“.
 *
 * Ergebnis (Lenni 22:08/22:10):
 * <ul>
 * <li>Bot-Mitgliederliste per Transfer richtig sortieren, Discord-Rolle „Mitglied“ des Clans tauschen;</li>
 * <li>Wartende, die reingehören, aber nicht auf LOST Family sind: Annahmeliste nach Clan getrennt mit Ping
 * an Lenni in den Anführer-Chat (die werden nicht verschoben, ihr Platz bleibt frei);</li>
 * <li>Pinglisten aller, die im Spiel noch wechseln müssen, in die Threads „Lost 1“ / „Lost 2“, Format
 * „Bitte nach LOST wechseln (n):“ und je Zeile {@code <@id> (Name)}, gepingt nur diese Nutzer.</li>
 * </ul>
 *
 * Schalter (automatik_einstellungen, Bereich „season“): modus = aus | vorschau | scharf (Vorgabe vorschau).
 * vorschau: zum Reset nur die Vorschau an Lenni (Ping) in den Bot-Befehle-Kanal, mit Knopf „Ausführen“, den
 * nur Anführer/Admins von LOST oder LOST 2 drücken können (mit Rückfrage; Schalter knopf). scharf: zum Reset
 * sofort ausführen. /seasonsortierung zeigt jederzeit eine Vorschau, ohne etwas zu ändern.
 */
public final class SeasonUmsortierung {

	public static final String BEREICH = "season";
	public static final String LOST = "#G02QU2LL";
	public static final String LOST2 = "#GCV02LUC";
	public static final String WARTELISTE = "warteliste";
	static final int PLAETZE = 50;
	static final String KANAL_BEFEHLE = CwKickpunkte.KANAL; // cr-🤖┋bot-befehle
	static final String KANAL_ANFUEHRER = "1405240786643058803"; // cr-🗃┋anführer-chat
	static final String THREAD_LOST = "1457813673799057459"; // „Lost 1“ unter cr-📣┋ankündigungen
	static final String THREAD_LOST2 = "1457813787343323406"; // „Lost 2“
	public static final String PING = CwKickpunkte.PING; // Lenni
	/** Knopf unter der Vorschau; die Millis der Liste hängen dran (commands.util.seasonsortierung). */
	public static final String KNOPF_ID = "season_ausfuehren_";
	/** Vorgabe für „ausgenommen“: Piku und bking stehen auf der F2P+Pass-Warteliste (Lenni 14.12. 07:11). */
	static final String AUSGENOMMEN_VORGABE = "#JP2L8LYYP,#R98RRUU";
	/** Nach dieser Zeit ist eine Liste nicht mehr die vom Season-Ende: kein Ausführen per Knopf. */
	static final long KNOPF_HOECHSTENS_MS = 72L * 3600 * 1000;
	static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");
	static final DateTimeFormatter ZEIT = DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm").withZone(BERLIN);

	private SeasonUmsortierung() {
	}

	public static String zeit(long ms) {
		return ZEIT.format(Instant.ofEpochMilli(ms));
	}

	// ---------- Daten ----------

	/** Ein Mitglied laut Bot-Datenbank (clan_members + players + users). */
	public record Mitglied(String tag, String name, String clan, String rolle, boolean admin, boolean markiert,
			String notiz, String discordId) {
		boolean fest() {
			return admin || "leader".equals(rolle) || "coleader".equals(rolle);
		}

		boolean versteckt() {
			return "hiddencoleader".equals(rolle);
		}
	}

	public record Wechsel(String tag, String name, String von, String nach) {
	}

	/** Das Ergebnis der Verteilung, noch ohne Discord und Spiel. */
	public record Plan(Map<String, String> soll, List<String> reihenfolge, List<Wechsel> wechsel,
			Map<String, Integer> belegt, List<String> fest, List<String> neuSeitListe, List<String> ausgenommen,
			List<String> nichtMehrDa, List<String> versteckt) {
	}

	public static String clanName(String tag) {
		return switch (tag) {
			case LOST -> "LOST";
			case LOST2 -> "LOST 2";
			case WARTELISTE -> "Warteliste";
			default -> tag;
		};
	}

	// ---------- Verteilung (ohne Datenbank, getestet) ----------

	/**
	 * @param liste        Einträge der League-Trophy-Liste in Dateireihenfolge
	 * @param db           aktuelle Mitglieder in LOST, LOST 2 und Warteliste (Tag → Mitglied)
	 * @param ausgenommen  Tags, die nicht verteilt werden (bleiben, wo sie sind)
	 * @param versteckteZaehlen versteckte Vize zählen gegen die 50 ihres Clans
	 */
	public static Plan plane(List<ListenDatei.Eintrag> liste, Map<String, Mitglied> db, Set<String> ausgenommen,
			boolean versteckteZaehlen) {
		Map<String, String> soll = new LinkedHashMap<>();
		Map<String, Integer> belegt = new HashMap<>(Map.of(LOST, 0, LOST2, 0, WARTELISTE, 0));
		List<String> fest = new ArrayList<>();
		List<String> neu = new ArrayList<>();
		List<String> aus = new ArrayList<>();
		List<String> weg = new ArrayList<>();
		List<String> versteckt = new ArrayList<>();
		Set<String> inListe = new HashSet<>();
		for (ListenDatei.Eintrag e : liste) {
			inListe.add(e.tag());
		}

		// Wer bleibt, wo er ist: Führung, versteckte Vize, Ausgenommene, Neue seit der Liste.
		for (Mitglied m : db.values()) {
			boolean zaehlt;
			if (m.versteckt()) {
				versteckt.add(m.tag());
				zaehlt = versteckteZaehlen;
			} else if (m.fest() && !WARTELISTE.equals(m.clan())) {
				fest.add(m.tag());
				zaehlt = true;
			} else if (ausgenommen.contains(m.tag())) {
				aus.add(m.tag());
				zaehlt = true;
			} else if (!inListe.contains(m.tag())) {
				neu.add(m.tag());
				zaehlt = true;
			} else {
				continue;
			}
			soll.put(m.tag(), m.clan());
			if (zaehlt) {
				belegt.merge(m.clan(), 1, Integer::sum);
			}
		}

		// Alle anderen der Reihe nach. Erst die Bestandsmitglieder von LOST und LOST 2 (Lenni 14.12.: aus LOST 2
		// rutscht niemand auf die Warteliste, Auf-/Abstieg nur zwischen LOST und LOST 2), danach füllt die
		// Warteliste nur, was frei bleibt. Älteste zählen wie normale Spieler (keine Rollenausnahme).
		List<String> reihenfolge = new ArrayList<>();
		for (ListenDatei.Eintrag e : liste) {
			if (db.get(e.tag()) == null && !weg.contains(e.tag())) {
				weg.add(e.tag());
			}
		}
		for (int durchgang = 0; durchgang < 2; durchgang++) {
			for (ListenDatei.Eintrag e : liste) {
				Mitglied m = db.get(e.tag());
				if (m == null || soll.containsKey(e.tag()) || (durchgang == 0) == WARTELISTE.equals(m.clan())) {
					continue;
				}
				String ziel;
				if (belegt.get(LOST) < PLAETZE) {
					ziel = LOST;
				} else if (belegt.get(LOST2) < PLAETZE || LOST2.equals(m.clan())) {
					ziel = LOST2; // Bestand von LOST 2 bleibt, auch wenn der Clan dadurch überfüllt wäre
				} else {
					ziel = WARTELISTE;
				}
				soll.put(e.tag(), ziel);
				belegt.merge(ziel, 1, Integer::sum);
				reihenfolge.add(e.tag());
			}
		}

		// Anzeige und Wechsel in Listenreihenfolge, nicht in der Reihenfolge der beiden Durchgänge.
		List<String> listenReihe = liste.stream().map(ListenDatei.Eintrag::tag).toList();
		reihenfolge.sort(java.util.Comparator.comparingInt(listenReihe::indexOf));
		List<Wechsel> wechsel = new ArrayList<>();
		for (String tag : reihenfolge) {
			Mitglied m = db.get(tag);
			if (!soll.get(tag).equals(m.clan())) {
				wechsel.add(new Wechsel(tag, m.name(), m.clan(), soll.get(tag)));
			}
		}
		return new Plan(soll, reihenfolge, wechsel, belegt, fest, neu, aus, weg, versteckt);
	}

	/** Eine Zeile der Pingliste: mit Discord-ID gepingt, sonst nur der Name. */
	public record Person(String tag, String name, String discordId) {
	}

	/** „Bitte nach LOST wechseln (n):“ wie Lennis Nachricht vom 13.12.2026. */
	public static String pingListe(String nachClan, List<Person> leute) {
		StringBuilder sb = new StringBuilder("**Bitte nach ").append(clanName(nachClan)).append(" wechseln (")
				.append(leute.size()).append("):**\n");
		for (Person p : leute) {
			String name = MessageUtil.unformat(p.name());
			if (p.discordId() != null) {
				sb.append("<@").append(p.discordId()).append("> (").append(name).append(")\n");
			} else {
				sb.append(name).append(" (").append(p.tag()).append(", nicht im Discord)\n");
			}
		}
		return sb.toString();
	}

	public static String annahmeListe(Map<String, List<Person>> jeClan) {
		StringBuilder sb = new StringBuilder("<@").append(PING)
				.append("> **Season-Umsortierung: bitte auf dem Bewerbungsserver annehmen** (gehören rein, sind aber "
						+ "noch nicht auf LOST Family):\n");
		for (String clan : List.of(LOST, LOST2)) {
			List<Person> l = jeClan.getOrDefault(clan, List.of());
			if (l.isEmpty()) {
				continue;
			}
			sb.append("\n**").append(clanName(clan)).append(" (").append(l.size()).append("):**\n");
			for (Person p : l) {
				sb.append(MessageUtil.unformat(p.name())).append(" (").append(p.tag()).append(")\n");
			}
		}
		return sb.toString();
	}

	// ---------- Season-Erkennung ----------

	static final Pattern STR = Pattern.compile("seasonal-trophy-road-(\\d{4})(\\d{2})");

	/** Laufende Season aus einem Spielerprofil, oder null. */
	static YearMonth seasonAus(JSONObject spieler) {
		YearMonth best = null;
		JSONObject ls = spieler.optJSONObject("leagueStatistics");
		if (ls != null && ls.optJSONObject("previousSeason") != null) {
			String id = ls.getJSONObject("previousSeason").optString("id", "");
			try {
				best = YearMonth.parse(id).plusMonths(1);
			} catch (RuntimeException e) {
				// unbekanntes Format, die andere Quelle zählt
			}
		}
		JSONObject pr = spieler.optJSONObject("progress");
		if (pr != null) {
			for (String k : pr.keySet()) {
				Matcher m = STR.matcher(k);
				if (m.matches()) {
					YearMonth y = YearMonth.of(Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)));
					if (best == null || y.isAfter(best)) {
						best = y;
					}
				}
			}
		}
		return best;
	}

	static YearMonth seasonJetzt() {
		ArrayList<String> stichprobe = DBUtil.getArrayListFromSQL(
				"SELECT player_tag FROM clan_members WHERE clan_tag IN ('" + LOST + "', '" + LOST2
						+ "') ORDER BY player_tag LIMIT 6",
				String.class);
		YearMonth best = null;
		for (String tag : stichprobe) {
			try {
				ApiResponse r = APIUtil.raw("GET", "/players/" + URLEncoder.encode(tag, StandardCharsets.UTF_8),
						java.util.Map.of(), null);
				if (r.status() != 200) {
					continue;
				}
				YearMonth y = seasonAus(new JSONObject(r.body()));
				if (y != null && (best == null || y.isAfter(best))) {
					best = y;
				}
			} catch (RuntimeException e) {
				// nächster Spieler
			}
		}
		return best;
	}

	/** Alle 10 min aus dem Bot-Scheduler. */
	public static synchronized void pruefe() {
		String modus = Einstellungen.text(BEREICH, "modus", "vorschau");
		YearMonth jetzt = seasonJetzt();
		if (jetzt == null) {
			return;
		}
		String bekannt = Einstellungen.text(BEREICH, "season_bekannt", null);
		long jetztMs = System.currentTimeMillis();
		if (bekannt == null) {
			Einstellungen.setzeWenn(BEREICH, "season_bekannt", null, jetzt.toString());
			Einstellungen.setze(BEREICH, "alt_bestaetigt", Long.toString(jetztMs));
			return;
		}
		YearMonth alt;
		try {
			alt = YearMonth.parse(bekannt);
		} catch (RuntimeException e) {
			Einstellungen.setze(BEREICH, "season_bekannt", jetzt.toString());
			return;
		}
		if (!jetzt.isAfter(alt)) {
			Einstellungen.setze(BEREICH, "alt_bestaetigt", Long.toString(jetztMs));
			return;
		}
		// Neue Season. Erst umstellen (genau einmal), dann handeln.
		if (!Einstellungen.setzeWenn(BEREICH, "season_bekannt", bekannt, jetzt.toString())) {
			return;
		}
		long bis = Long.parseLong(Einstellungen.text(BEREICH, "alt_bestaetigt", Long.toString(jetztMs)));
		System.out.println("Season-Umsortierung: Season-Wechsel " + alt + " → " + jetzt + " erkannt (Modus " + modus + ")");
		if ("aus".equalsIgnoreCase(modus)) {
			return;
		}
		File ordner = new File(leaguetrophylist.getRunningJarDirectory(), "CRManager_ListFiles");
		Long liste = waehleListe(ordner, bis);
		if (liste == null) {
			Nachricht.sende(KANAL_BEFEHLE, "<@" + PING + "> Season-Wechsel " + alt + " → " + jetzt
					+ " erkannt, aber keine League-Trophy-Liste aus der Zeit davor gefunden. Bitte von Hand sortieren.",
					PING);
			return;
		}
		if ("scharf".equalsIgnoreCase(modus)) {
			ausfuehren(liste, "automatisch zum Season-Wechsel " + alt + " → " + jetzt);
		} else {
			vorschauPosten(liste, "Season-Wechsel " + alt + " → " + jetzt);
		}
	}

	/**
	 * Die letzte Liste bis {@code bisMs}. Ist deren Ligasumme schon eingebrochen (Liste nach dem Reset
	 * erstellt, bevor der Bot ihn bemerkte), die letzte davor, die noch mindestens 60 % der höchsten
	 * Ligasumme der 36 Stunden davor hat.
	 */
	static Long waehleListe(File ordner, long bisMs) {
		NavigableMap<Long, File> alle = ListenDatei.alle(ordner).headMap(bisMs, true)
				.tailMap(bisMs - 36L * 3600 * 1000, true).descendingMap();
		Map<Long, Integer> summen = new LinkedHashMap<>();
		int max = 0;
		for (Map.Entry<Long, File> e : alle.entrySet()) {
			try {
				int s = ListenDatei.lies(e.getValue()).stream().mapToInt(ListenDatei.Eintrag::liga).sum();
				summen.put(e.getKey(), s);
				max = Math.max(max, s);
			} catch (Exception ex) {
				System.err.println("Season-Umsortierung: Liste " + e.getValue().getName() + " unlesbar: " + ex);
			}
		}
		for (Map.Entry<Long, Integer> e : summen.entrySet()) {
			if (e.getValue() >= max * 0.6 && e.getValue() > 0) {
				return e.getKey();
			}
		}
		return null;
	}

	// ---------- Mit Datenbank, Discord und Spiel ----------

	static Map<String, Mitglied> mitgliederAusDb() {
		Map<String, Mitglied> m = new LinkedHashMap<>();
		String sql = "SELECT m.player_tag, m.clan_tag, m.clan_role, coalesce(m.marked, false), m.note, p.name, "
				+ "p.discord_id, coalesce(u.is_admin, false) FROM clan_members m "
				+ "LEFT JOIN players p ON p.cr_tag = m.player_tag LEFT JOIN users u ON u.discord_id = p.discord_id "
				+ "WHERE m.clan_tag IN (?, ?, ?) ORDER BY m.player_tag";
		try (PreparedStatement ps = Connection.getConnection().prepareStatement(sql)) {
			ps.setString(1, LOST);
			ps.setString(2, LOST2);
			ps.setString(3, WARTELISTE);
			try (ResultSet rs = ps.executeQuery()) {
				while (rs.next()) {
					String tag = rs.getString(1);
					String name = rs.getString(6);
					m.put(tag, new Mitglied(tag, name == null ? tag : name, rs.getString(2), rs.getString(3),
							rs.getBoolean(8), rs.getBoolean(4), rs.getString(5), rs.getString(7)));
				}
			}
		} catch (SQLException e) {
			throw new IllegalStateException("Mitglieder nicht lesbar: " + e.getMessage(), e);
		}
		return m;
	}

	static Set<String> ausgenommen() {
		Set<String> s = new LinkedHashSet<>();
		for (String t : Einstellungen.text(BEREICH, "ausgenommen", AUSGENOMMEN_VORGABE).split(",")) {
			if (!t.isBlank()) {
				s.add(SpielerTag.normalisiere(t.trim()));
			}
		}
		return s;
	}

	/** Wer ist im Spiel in welchem Clan? null = API nicht erreichbar. */
	static Map<String, String> spielStand() {
		Map<String, String> stand = new HashMap<>();
		for (String clan : List.of(LOST, LOST2)) {
			List<String> tags = Mitgliedsverlauf.spielMitglieder(clan);
			if (tags == null) {
				return null;
			}
			for (String t : tags) {
				stand.put(t, clan);
			}
		}
		return stand;
	}

	static Guild gilde() {
		return Bot.getJda() == null ? null : Bot.getJda().getGuildById(Bot.guild_id);
	}

	static boolean imDiscord(Guild g, String discordId) {
		if (g == null || discordId == null) {
			return false;
		}
		return g.getMemberById(discordId) != null;
	}

	/** Alles, was eine Vorschau oder ein Ausführen braucht. */
	record Lage(long listeMs, List<ListenDatei.Eintrag> liste, Map<String, Mitglied> db, Plan plan,
			Map<String, String> spiel, Map<String, List<Person>> annahme, Map<String, List<Person>> wechselnImSpiel,
			Set<String> nichtImDiscord) {
	}

	static Lage lage(long listeMs, Map<String, Mitglied> db, Map<String, String> spiel, Guild g) throws Exception {
		File ordner = new File(leaguetrophylist.getRunningJarDirectory(), "CRManager_ListFiles");
		File datei = new File(ordner, "Liste_" + listeMs + ".txt");
		if (!datei.isFile()) {
			throw new IllegalArgumentException("Liste " + listeMs + " gibt es nicht.");
		}
		List<ListenDatei.Eintrag> liste = ListenDatei.lies(datei);
		Plan plan = plane(liste, db, ausgenommen(), Einstellungen.an(BEREICH, "versteckte_vize_zaehlen", false));
		return lageAus(listeMs, liste, db, plan, spiel, d -> imDiscord(g, d));
	}

	/** Ohne Discord/Datei: Annahmeliste und Spiel-Wechsel aus Plan, Spielstand und Discord-Prüfung. */
	static Lage lageAus(long listeMs, List<ListenDatei.Eintrag> liste, Map<String, Mitglied> db, Plan plan,
			Map<String, String> spiel, java.util.function.Predicate<String> imDiscord) {
		Map<String, List<Person>> annahme = new HashMap<>();
		Map<String, List<Person>> wechseln = new HashMap<>();
		Set<String> nichtImDiscord = new HashSet<>();
		Set<String> annahmeTags = new HashSet<>();
		for (Mitglied m : db.values()) {
			if (!imDiscord.test(m.discordId())) {
				nichtImDiscord.add(m.tag());
			}
		}
		for (Wechsel w : plan.wechsel()) {
			Mitglied m = db.get(w.tag());
			boolean dc = !nichtImDiscord.contains(w.tag());
			if (WARTELISTE.equals(w.von()) && !WARTELISTE.equals(w.nach()) && !dc) {
				annahme.computeIfAbsent(w.nach(), k -> new ArrayList<>()).add(new Person(w.tag(), m.name(), null));
				annahmeTags.add(w.tag());
			}
		}
		if (spiel != null) {
			// In Listenreihenfolge, dann die Übrigen: alle Nicht-Führungsspieler, deren Soll-Clan LOST/LOST 2 ist.
			List<String> reihe = new ArrayList<>(plan.reihenfolge());
			for (String t : plan.soll().keySet()) {
				if (!reihe.contains(t)) {
					reihe.add(t);
				}
			}
			for (String t : reihe) {
				String ziel = plan.soll().get(t);
				Mitglied m = db.get(t);
				if (m == null || m.fest() || m.versteckt() || annahmeTags.contains(t)
						|| (!LOST.equals(ziel) && !LOST2.equals(ziel))) {
					continue;
				}
				if (ziel.equals(spiel.get(t))) {
					continue;
				}
				boolean dc = imDiscord.test(m.discordId());
				wechseln.computeIfAbsent(ziel, k -> new ArrayList<>())
						.add(new Person(t, m.name(), dc ? m.discordId() : null));
			}
		}
		return new Lage(listeMs, liste, db, plan, spiel, annahme, wechseln, nichtImDiscord);
	}

	// ---------- Texte ----------

	static String kurzbericht(Lage l, String anlass, boolean ausgefuehrt, List<String> fehler) {
		Plan p = l.plan();
		StringBuilder sb = new StringBuilder();
		sb.append("**Season-Umsortierung").append(ausgefuehrt ? " – ausgeführt" : " – Vorschau, nichts geändert")
				.append("**\n");
		if (anlass != null) {
			sb.append(anlass).append("\n");
		}
		sb.append("Grundlage: League-Trophy-Liste vom ").append(ZEIT.format(Instant.ofEpochMilli(l.listeMs())))
				.append(" (").append(l.liste().size()).append(" Spieler), Reihenfolge wie /leaguetrophylist.\n");
		sb.append("Danach: LOST ").append(p.belegt().get(LOST)).append(", LOST 2 ").append(p.belegt().get(LOST2))
				.append(", Warteliste ").append(p.belegt().get(WARTELISTE)).append(" (zählend).\n");
		List<String> auf = new ArrayList<>();
		List<String> ab = new ArrayList<>();
		List<String> rein = new ArrayList<>();
		List<String> raus = new ArrayList<>();
		for (Wechsel w : p.wechsel()) {
			String n = MessageUtil.unformat(w.name());
			if (LOST2.equals(w.von()) && LOST.equals(w.nach())) {
				auf.add(n);
			} else if (LOST.equals(w.von()) && LOST2.equals(w.nach())) {
				ab.add(n);
			} else if (WARTELISTE.equals(w.von())) {
				rein.add(n + " → " + clanName(w.nach()));
			} else {
				raus.add(n + " (" + clanName(w.von()) + ")");
			}
		}
		sb.append("Im Bot ").append(ausgefuehrt ? "verschoben" : "zu verschieben").append(": ").append(p.wechsel().size())
				.append("\n");
		zeile(sb, "Aufstieg LOST 2 → LOST", auf);
		zeile(sb, "Abstieg LOST → LOST 2", ab);
		zeile(sb, "Von der Warteliste", rein);
		zeile(sb, "Auf die Warteliste", raus);
		int nachLost = l.wechselnImSpiel().getOrDefault(LOST, List.of()).size();
		int nachLost2 = l.wechselnImSpiel().getOrDefault(LOST2, List.of()).size();
		if (l.spiel() == null) {
			sb.append("Spielstand nicht abrufbar – Pinglisten fehlen.\n");
		} else {
			sb.append("Im Spiel wechseln müssen: ").append(nachLost).append(" nach LOST, ").append(nachLost2)
					.append(" nach LOST 2").append(ausgefuehrt ? " (Pinglisten in Lost 1 / Lost 2)" : "")
					.append(".\n");
		}
		int annahme = l.annahme().values().stream().mapToInt(List::size).sum();
		if (annahme > 0) {
			sb.append("Annahme auf dem Bewerbungsserver nötig: ").append(annahme)
					.append(ausgefuehrt ? " (Liste im Anführer-Chat)" : "").append(".\n");
		}
		List<String> markiert = new ArrayList<>();
		for (Mitglied m : l.db().values()) {
			if (m.markiert() && p.soll().containsKey(m.tag())) {
				markiert.add(MessageUtil.unformat(m.name()) + " → " + clanName(p.soll().get(m.tag()))
						+ (m.notiz() == null || m.notiz().isBlank() ? "" : " („" + MessageUtil.unformat(m.notiz()) + "“)"));
			}
		}
		zeile(sb, "Markiert, bitte ansehen", markiert);
		if (!p.ausgenommen().isEmpty()) {
			zeile(sb, "Ausgenommen (bleiben)", namen(l, p.ausgenommen()));
		}
		if (!p.neuSeitListe().isEmpty()) {
			zeile(sb, "Neu seit der Liste (bleiben)", namen(l, p.neuSeitListe()));
		}
		if (fehler != null && !fehler.isEmpty()) {
			sb.append("**Fehler:** ").append(String.join("; ", fehler)).append("\n");
		}
		return sb.toString();
	}

	private static List<String> namen(Lage l, Collection<String> tags) {
		List<String> n = new ArrayList<>();
		for (String t : tags) {
			Mitglied m = l.db().get(t);
			n.add(MessageUtil.unformat(m == null ? t : m.name()));
		}
		return n;
	}

	private static void zeile(StringBuilder sb, String titel, List<String> l) {
		if (!l.isEmpty()) {
			sb.append(titel).append(" (").append(l.size()).append("): ").append(String.join(", ", l)).append("\n");
		}
	}

	static String detailDatei(Lage l, String kurz) {
		Plan p = l.plan();
		StringBuilder sb = new StringBuilder(kurz.replace("**", "")).append("\n");
		Map<String, ListenDatei.Eintrag> ausListe = new HashMap<>();
		for (ListenDatei.Eintrag e : l.liste()) {
			ausListe.putIfAbsent(e.tag(), e);
		}
		for (String clan : List.of(LOST, LOST2, WARTELISTE)) {
			sb.append("\n== ").append(clanName(clan)).append(" ==\n");
			int i = 1;
			List<String> reihe = new ArrayList<>();
			for (String t : p.soll().keySet()) {
				Mitglied m = l.db().get(t);
				if (clan.equals(p.soll().get(t)) && m != null && (m.fest() || m.versteckt())) {
					reihe.add(t);
				}
			}
			for (String t : p.reihenfolge()) {
				if (clan.equals(p.soll().get(t))) {
					reihe.add(t);
				}
			}
			for (String t : p.soll().keySet()) {
				if (clan.equals(p.soll().get(t)) && !reihe.contains(t)) {
					reihe.add(t);
				}
			}
			for (String t : reihe) {
				Mitglied m = l.db().get(t);
				ListenDatei.Eintrag e = ausListe.get(t);
				sb.append(String.format("%3d. %s (%s)", i++, m.name(), t));
				if (e != null) {
					sb.append(" Liga ").append(e.liga()).append(", ")
							.append(e.liga() == 7 ? e.medaillen() + " Medaillen" : e.trophaeen() + " Trophäen");
				}
				sb.append(" | Bot: ").append(clanName(m.clan()));
				if (l.spiel() != null) {
					String s = l.spiel().get(t);
					sb.append(" | Spiel: ").append(s == null ? "in keinem der beiden" : clanName(s));
				}
				sb.append(" | Discord: ").append(m.discordId() == null ? "nicht verlinkt"
						: l.nichtImDiscord().contains(t) ? "nicht auf LOST Family" : "ja");
				if (m.fest()) {
					sb.append(" [Führung, bleibt]");
				} else if (m.versteckt()) {
					sb.append(" [versteckter Vize, bleibt]");
				} else if (p.ausgenommen().contains(t)) {
					sb.append(" [ausgenommen, bleibt]");
				} else if (p.neuSeitListe().contains(t)) {
					sb.append(" [neu seit der Liste, bleibt]");
				}
				if (!clan.equals(m.clan())) {
					sb.append("  <-- wechselt von ").append(clanName(m.clan()));
				}
				sb.append("\n");
			}
		}
		if (!p.nichtMehrDa().isEmpty()) {
			sb.append("\nIn der Liste, aber nicht (mehr) in LOST, LOST 2 oder der Warteliste: ").append(String.join(", ", p.nichtMehrDa()))
					.append("\n");
		}
		if (l.spiel() != null) {
			sb.append("\n== Pinglisten (Lost 1 / Lost 2) ==\n");
			sb.append(pingListe(LOST, l.wechselnImSpiel().getOrDefault(LOST, List.of()))).append("\n");
			sb.append(pingListe(LOST2, l.wechselnImSpiel().getOrDefault(LOST2, List.of()))).append("\n");
		}
		if (!l.annahme().isEmpty()) {
			sb.append("\n== Annahmeliste (Anführer-Chat) ==\n").append(annahmeListe(l.annahme()));
		}
		return sb.toString();
	}

	// ---------- Vorschau und Ausführen ----------

	/** Steht die Liste im Merker (kommagetrennte Millis aller ausgeführten Listen)? */
	public static boolean schonAusgefuehrt(long listeMs, String merker) {
		if (merker == null) {
			return false;
		}
		for (String m : merker.split(",")) {
			if (m.trim().equals(Long.toString(listeMs))) {
				return true;
			}
		}
		return false;
	}

	public static void vorschauPosten(long listeMs, String anlass) {
		try {
			Lage l = lage(listeMs, mitgliederAusDb(), spielStand(), gilde());
			String kurz = "<@" + PING + "> " + kurzbericht(l, anlass, false, null);
			// Knopf erst nach Lennis Okay (erster Season-Reset nur Probelauf): Vorgabe aus.
			boolean knopf = Einstellungen.an(BEREICH, "knopf", false);
			if (knopf) {
				kurz += "\nPasst das? Anführer/Admin: Knopf drücken, dann wird es ausgeführt (Bot-Liste, Rollen, "
						+ "Pinglisten, Annahmeliste).";
			}
			String datei = detailDatei(l, kurz);
			Nachricht.sendeMitKnopf(KANAL_BEFEHLE, kurz, "Season-Vorschau.txt", datei,
					knopf ? KNOPF_ID + listeMs : null, "Ausführen", PING);
		} catch (Exception e) {
			System.err.println("Season-Umsortierung: Vorschau gescheitert: " + e);
			e.printStackTrace();
			Nachricht.sende(KANAL_BEFEHLE, "<@" + PING + "> Season-Umsortierung: Vorschau gescheitert ("
					+ e.getClass().getSimpleName() + "). Bitte von Hand sortieren.", PING);
		}
	}

	/** Ausführen höchstens einmal je Liste. Gibt den Kurzbericht zurück. */
	public static synchronized String ausfuehren(long listeMs, String anlass) {
		String schon = Einstellungen.text(BEREICH, "ausgefuehrt_liste", null);
		if (schonAusgefuehrt(listeMs, schon)) {
			return "Diese Liste wurde schon ausgeführt.";
		}
		Map<String, String> spiel = spielStand();
		Guild g = gilde();
		Lage l;
		try {
			l = lage(listeMs, mitgliederAusDb(), spiel, g);
		} catch (Exception e) {
			return "Ausführen gescheitert, nichts geändert: " + e.getMessage();
		}
		// Alle ausgeführten Listen merken, nicht nur die letzte (sonst wäre ein älterer Knopf wieder gültig).
		if (!Einstellungen.setze(BEREICH, "ausgefuehrt_liste",
				schon == null || schon.isBlank() ? Long.toString(listeMs) : schon + "," + listeMs)) {
			return "Ausführen abgebrochen: Merker nicht speicherbar, nichts geändert.";
		}
		List<String> fehler = new ArrayList<>();
		Set<String> annahmeTags = new HashSet<>();
		l.annahme().values().forEach(list -> list.forEach(p -> annahmeTags.add(p.tag())));
		int verschoben = 0;
		for (Wechsel w : l.plan().wechsel()) {
			if (annahmeTags.contains(w.tag())) {
				continue; // erst nach der Annahme
			}
			int n = DBUtil.executeUpdateZaehle(
					"UPDATE clan_members SET clan_tag = ?, clan_role = 'member' WHERE player_tag = ? AND clan_tag = ?",
					w.nach(), w.tag(), w.von());
			if (n != 1) {
				fehler.add(MessageUtil.unformat(w.name()) + " nicht verschoben");
				continue;
			}
			verschoben++;
			String f = rollenTauschen(g, l.db().get(w.tag()).discordId(), w.von(), w.nach());
			if (f != null) {
				fehler.add(MessageUtil.unformat(w.name()) + ": " + f);
			}
		}
		String kurz = kurzbericht(l, anlass, true, fehler) + "Verschoben: " + verschoben + " von "
				+ (l.plan().wechsel().size() - annahmeTags.size()) + ".\n";
		Nachricht.sendeMitDatei(KANAL_BEFEHLE, kurz, "Season-Umsortierung.txt", detailDatei(l, kurz));
		if (l.spiel() != null) {
			for (String clan : List.of(LOST, LOST2)) {
				List<Person> leute = l.wechselnImSpiel().getOrDefault(clan, List.of());
				if (leute.isEmpty()) {
					continue;
				}
				List<String> ids = new ArrayList<>();
				leute.forEach(p -> {
					if (p.discordId() != null) {
						ids.add(p.discordId());
					}
				});
				Nachricht.sende(LOST.equals(clan) ? THREAD_LOST : THREAD_LOST2, pingListe(clan, leute), ids);
			}
		}
		if (!l.annahme().isEmpty()) {
			Nachricht.sende(KANAL_ANFUEHRER, annahmeListe(l.annahme()), PING);
		}
		System.out.println("Season-Umsortierung ausgeführt (Liste " + listeMs + "): " + verschoben + " verschoben, "
				+ fehler.size() + " Fehler");
		return kurz;
	}

	/** Tauscht die Rolle „Mitglied“ des alten gegen die des neuen Clans; null = gut gegangen. */
	static String rollenTauschen(Guild g, String discordId, String von, String nach) {
		if (g == null || discordId == null) {
			return discordId == null ? null : "keine Gilde";
		}
		Member mem = g.getMemberById(discordId);
		if (mem == null) {
			return null; // nicht auf dem Server, keine Rolle zu tauschen
		}
		try {
			if (!WARTELISTE.equals(von)) {
				Role r = rolle(g, von);
				if (r != null && mem.getRoles().contains(r)) {
					g.removeRoleFromMember(mem, r).complete();
				}
			}
			if (!WARTELISTE.equals(nach)) {
				Role r = rolle(g, nach);
				if (r == null) {
					return "Rolle von " + clanName(nach) + " fehlt";
				}
				if (!mem.getRoles().contains(r)) {
					g.addRoleToMember(mem, r).complete();
				}
			}
			return null;
		} catch (RuntimeException e) {
			return "Rolle nicht getauscht (" + e.getClass().getSimpleName() + ")";
		}
	}

	private static Role rolle(Guild g, String clan) {
		String id = new datawrapper.Clan(clan).getRoleID(datawrapper.Clan.Role.MEMBER);
		return id == null ? null : g.getRoleById(id);
	}

	/** Was zum Season-Reset wirklich passiert, je nach Schaltern modus und knopf (für /seasonsortierung). */
	static String modusZeile(String modus, boolean knopf) {
		if ("scharf".equalsIgnoreCase(modus)) {
			return "Modus: scharf – zum Season-Reset geht es automatisch los.";
		}
		if ("aus".equalsIgnoreCase(modus)) {
			return "Modus: aus – zum Season-Reset passiert nichts.";
		}
		return "Modus: vorschau – zum Season-Reset bekommt Lenni die Vorschau"
				+ (knopf ? " mit Knopf „Ausführen“." : ", ohne Knopf; verschoben wird nichts.");
	}

	/** Für /seasonsortierung: Vorschau-Text (ohne Pings) und Datei. */
	public static String[] vorschau(long listeMs) throws Exception {
		Lage l = lage(listeMs, mitgliederAusDb(), spielStand(), gilde());
		String kurz = kurzbericht(l, modusZeile(Einstellungen.text(BEREICH, "modus", "vorschau"),
				Einstellungen.an(BEREICH, "knopf", false)), false, null);
		return new String[] { kurz, detailDatei(l, kurz) };
	}

	/** Für Tests und /seasonsortierung: die neueste Liste. */
	public static Long neuesteListe() {
		File ordner = new File(leaguetrophylist.getRunningJarDirectory(), "CRManager_ListFiles");
		TreeMap<Long, File> alle = ListenDatei.alle(ordner);
		return alle.isEmpty() ? null : alle.lastKey();
	}
}
