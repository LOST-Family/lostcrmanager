package util;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.json.JSONArray;
import org.json.JSONObject;

import commands.kickpoints.kpadd;
import datautil.APIUtil;
import datautil.ApiResponse;
import datautil.DBUtil;
import datawrapper.Clan;
import datawrapper.Kickpoint;
import datawrapper.KickpointReason;
import datawrapper.MemberSignoff;
import datawrapper.Player;
import lostcrmanager.Bot;

/**
 * Automatische CW-Kickpunkte für LOST und LOST 2 (Wunsch Lenni, Freigabe Pixel 12.12.2026).
 *
 * Regel der beiden Clans:
 * - Flussrennen nicht teilgenommen (keine Decks gespielt) → Grund „Flussrennen nicht teilgenommen“
 * - Schiff nach Kampftag 3 im Ziel → unter 1100 Punkten „… unter 1100 Punkte bei 3 gespielten Tagen“
 * - sonst (4 Tage) → unter 1500 Punkten „… unter 1500 Punkte bei 4 gespielten Tagen“
 * - Anführer und Vize (auch versteckte) nie, Abgemeldete werden übersprungen.
 * - Nur wer alle vier Kampftage im Spiel-Clan war (Lenni 14.12.2026: „nicht erst am 3. Tag
 *   beigetreten“). Das Beitrittsdatum kennt weder API noch Datenbank; der Bot führt es selbst
 *   ({@link Mitgliedsverlauf}, Sichtung alle 20 min). Weiß er es nicht, vergibt er nichts.
 *
 * Ob das Schiff nach Tag 3 im Ziel war, steht nach Wochenende nicht mehr in der API
 * (riverracelog kennt nur die Summe). Deshalb merkt sich der Bot das während der Woche
 * (Tabelle cw_kp_wochen), sobald der Tagesabschluss von Kampftag 3 in currentriverrace steht.
 *
 * Solange cw_kp_einstellungen.scharf nicht 'true' ist, vergibt er nichts, sondern postet
 * nur, wer was bekommen hätte (Probelauf). Die Liste geht ohne Ping in den Kanal; Lenni wird
 * nur noch gepingt, wenn jemand das Maximum erreicht hat und gekickt werden muss (Lenni
 * 14.12.2026), und zwar mit genau dieser Information.
 */
public final class CwKickpunkte {

	static final List<String> CLANS = List.of("#G02QU2LL", "#GCV02LUC");
	static final String KANAL = "1414609832215838831"; // cr-🤖┋bot-befehle
	static final String PING = "552418496768901122"; // Lenni
	static final int ZIEL = 10000;
	static final int SCHWELLE_3 = 1100;
	static final int SCHWELLE_4 = 1500;
	static final String GRUND_NICHT = "Flussrennen nicht teilgenommen";
	static final String GRUND_3 = "Flussrennen (Clankrieg / Cw) unter 1100 Punkte bei 3 gespielten Tagen";
	static final String GRUND_4 = "Flussrennen (Clankrieg / Cw) unter 1500 Punkte bei 4 gespielten Tagen";
	/** Ältere Rennen (etwa beim ersten Start) werden nicht nachträglich ausgewertet. */
	static final int HOECHSTENS_TAGE_ALT = 2;
	/** Rennbeginn = Ende des Rennens (createdDate im riverracelog) minus vier Kampftage. */
	static final Duration KAMPFTAGE = Duration.ofDays(4);
	/**
	 * Wer in der ersten Stunde von Kampftag 1 beitritt, hat noch alle Tage voll und zählt als dabei.
	 * Geprüft wird bis einen halben Tag vor Rennende (danach wechseln manche schon für die nächste
	 * Season, das soll keinen Kickpunkt verhindern).
	 */
	static final Duration NACHFRIST_BEGINN = Duration.ofHours(1);
	static final Duration VOR_ENDE = Duration.ofHours(12);
	/** Liegt die nächste Sichtung weiter weg, weiß der Bot nicht, wer dabei war. */
	static final Duration LUECKE = Duration.ofHours(6);

	private CwKickpunkte() {
	}

	public static void tabellenAnlegen() {
		DBUtil.executeUpdate("CREATE TABLE IF NOT EXISTS cw_kp_wochen (clan_tag TEXT NOT NULL, rennen_ende DATE NOT NULL, "
				+ "ziel_nach_tag3 BOOLEAN, tag3_gesehen TIMESTAMPTZ, ausgewertet TIMESTAMPTZ, scharf BOOLEAN, "
				+ "PRIMARY KEY (clan_tag, rennen_ende))");
		DBUtil.executeUpdate("CREATE TABLE IF NOT EXISTS cw_kp_einstellungen (schluessel TEXT PRIMARY KEY, wert TEXT)");
	}

	/** Stündlich aus dem Bot-Scheduler. */
	public static synchronized void pruefe() {
		for (String clan : CLANS) {
			try {
				merkeTag3(clan);
			} catch (Exception e) {
				System.err.println("CW-KP: Tag 3 für " + clan + " nicht lesbar: " + e);
			}
			try {
				werteAus(clan);
			} catch (VirtualMachineError e) {
				throw e;
			} catch (Throwable e) {
				System.err.println("CW-KP: Auswertung für " + clan + " fehlgeschlagen: " + e);
				e.printStackTrace();
			}
		}
	}

	// ---------- Tag 3 während der Woche merken ----------

	static void merkeTag3(String clan) {
		ApiResponse r = APIUtil.raw("GET", "/clans/" + enc(clan) + "/currentriverrace", Map.of(), null);
		if (r.status() != 200) {
			return;
		}
		JSONObject cur = new JSONObject(r.body());
		Boolean ziel = zielNachTag3(cur, clan);
		if (ziel == null) {
			return;
		}
		LocalDate ende = LocalDate.now(ZoneOffset.UTC).with(TemporalAdjusters.nextOrSame(DayOfWeek.MONDAY));
		DBUtil.executeUpdate("INSERT INTO cw_kp_wochen (clan_tag, rennen_ende, ziel_nach_tag3, tag3_gesehen) "
				+ "VALUES (?, ?, ?, now()) ON CONFLICT (clan_tag, rennen_ende) DO NOTHING", clan,
				java.sql.Date.valueOf(ende), ziel);
	}

	/**
	 * null = Kampftag 3 noch nicht abgeschlossen (oder keine Kampftage).
	 * Kolosseum-Woche: kein 10000er-Ziel, also immer 4 Tage.
	 */
	static Boolean zielNachTag3(JSONObject cur, String clan) {
		String typ = cur.optString("periodType", "");
		// In den Trainingstagen stehen noch die Logs der Vorwoche drin – die würden sonst
		// der kommenden Woche zugeordnet.
		if (!"warDay".equals(typ) && !"colosseum".equals(typ)) {
			return null;
		}
		JSONArray logs = cur.optJSONArray("periodLogs");
		if (logs == null) {
			return null;
		}
		boolean tag3Fertig = false;
		boolean ziel = false;
		for (int i = 0; i < logs.length(); i++) {
			JSONObject log = logs.getJSONObject(i);
			int tag = log.getInt("periodIndex") % 7 - 2; // 3..6 = Kampftag 1..4
			if (tag < 1 || tag > 3) {
				continue;
			}
			if (tag == 3) {
				tag3Fertig = true;
			}
			JSONArray items = log.optJSONArray("items");
			for (int j = 0; items != null && j < items.length(); j++) {
				JSONObject it = items.getJSONObject(j);
				if (clan.equals(it.getJSONObject("clan").optString("tag"))
						&& it.optInt("progressEndOfDay", 0) >= ZIEL) {
					ziel = true;
				}
			}
		}
		if (!tag3Fertig) {
			return null;
		}
		return "colosseum".equals(typ) ? Boolean.FALSE : ziel;
	}

	// ---------- Auswertung nach Wochenende ----------

	record Ergebnis(Player spieler, String grund, Integer punkte, int decks) {
	}

	static void werteAus(String clan) {
		ApiResponse r = APIUtil.raw("GET", "/clans/" + enc(clan) + "/riverracelog", Map.of("limit", "1"), null);
		if (r.status() != 200) {
			return;
		}
		JSONArray items = new JSONObject(r.body()).optJSONArray("items");
		if (items == null || items.isEmpty()) {
			return;
		}
		JSONObject rennen = items.getJSONObject(0);
		String erstellt = rennen.getString("createdDate"); // 20261207T093304.000Z
		LocalDate ende = LocalDate.parse(erstellt.substring(0, 8), java.time.format.DateTimeFormatter.BASIC_ISO_DATE);
		Instant endeZeit = rennEnde(erstellt);
		if (ende.isBefore(LocalDate.now(ZoneOffset.UTC).minusDays(HOECHSTENS_TAGE_ALT))) {
			return;
		}
		// DBUtil liest die Spalte unter dem zweiten Wort der Abfrage – „ausgewertet::text“ gab es nie,
		// die Abfrage lieferte immer null (geschützt hat nur das bedingte INSERT weiter unten).
		Boolean schon = DBUtil.getValueFromSQL(
				"SELECT fertig FROM (SELECT ausgewertet IS NOT NULL AS fertig FROM cw_kp_wochen "
						+ "WHERE clan_tag = ? AND rennen_ende = ?) x",
				Boolean.class, clan, java.sql.Date.valueOf(ende));
		if (Boolean.TRUE.equals(schon)) {
			return;
		}
		JSONObject clanJson = null;
		for (Object o : rennen.getJSONArray("standings")) {
			JSONObject c = ((JSONObject) o).getJSONObject("clan");
			if (clan.equals(c.getString("tag"))) {
				clanJson = c;
			}
		}
		if (clanJson == null) {
			return;
		}
		Boolean ziel = DBUtil.getValueFromSQL(
				"SELECT ziel_nach_tag3 FROM cw_kp_wochen WHERE clan_tag = ? AND rennen_ende = ?", Boolean.class, clan,
				java.sql.Date.valueOf(ende));
		boolean scharf = "true".equals(DBUtil.getValueFromSQL(
				"SELECT wert FROM cw_kp_einstellungen WHERE schluessel = 'scharf'", String.class));

		// Erst als ausgewertet markieren, dann vergeben: lieber einmal zu wenig als doppelt.
		int n = DBUtil.executeUpdateZaehle("INSERT INTO cw_kp_wochen (clan_tag, rennen_ende, ausgewertet, scharf) "
				+ "VALUES (?, ?, now(), ?) ON CONFLICT (clan_tag, rennen_ende) DO UPDATE SET ausgewertet = now(), "
				+ "scharf = EXCLUDED.scharf WHERE cw_kp_wochen.ausgewertet IS NULL", clan, java.sql.Date.valueOf(ende),
				scharf);
		if (n != 1) {
			return;
		}
		try {
			auswerten(clan, clanJson, ende, endeZeit, ziel, scharf);
		} catch (RuntimeException | Error e) {
			// Schon als ausgewertet markiert: nicht stumm bleiben, sonst wartet Lenni vergeblich.
			Nachricht.sende(KANAL, "<@" + PING + "> Die automatische CW-Auswertung für " + clan
					+ " ist fehlgeschlagen. Bitte diese Woche per /cwfails prüfen.", PING);
			throw e;
		}
	}

	/** „20261214T094705.000Z“ → Instant. */
	static Instant rennEnde(String createdDate) {
		return java.time.ZonedDateTime
				.parse(createdDate, java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss.SSSX"))
				.toInstant();
	}

	/** War der Spieler alle Kampftage des Rennens, das zu endeZeit endete, im Spiel-Clan? */
	static Mitgliedsverlauf.Status alleTageDabei(String clan, String tag, Instant endeZeit) {
		Instant beginn = endeZeit.minus(KAMPFTAGE);
		return Mitgliedsverlauf.durchgehend(Mitgliedsverlauf.SPIEL, clan, tag, beginn.plus(NACHFRIST_BEGINN),
				endeZeit.minus(VOR_ENDE), LUECKE);
	}

	private static void auswerten(String clan, JSONObject clanJson, LocalDate ende, Instant endeZeit, Boolean ziel,
			boolean scharf) {

		Map<String, int[]> teilnahme = new HashMap<>(); // tag → {fame, decksUsed}
		for (Object o : clanJson.getJSONArray("participants")) {
			JSONObject p = (JSONObject) o;
			teilnahme.put(p.getString("tag"), new int[] { p.optInt("fame", 0), p.optInt("decksUsed", 0) });
		}

		Clan c = new Clan(clan);
		List<Ergebnis> liste = new ArrayList<>();
		List<String> abgemeldet = new ArrayList<>();
		List<String> nichtAlleTage = new ArrayList<>();
		List<String> unbekannt = new ArrayList<>();
		for (Player p : c.getPlayersDB()) {
			Player.RoleType rolle = p.getRole();
			if (rolle == Player.RoleType.LEADER || rolle == Player.RoleType.COLEADER
					|| rolle == Player.RoleType.ADMIN || p.isHiddenColeader()) {
				continue;
			}
			if (MemberSignoff.isSignedOff(p.getTag())) {
				abgemeldet.add(MessageUtil.unformat(p.getNameDB()));
				continue;
			}
			int[] t = teilnahme.get(p.getTag());
			String grund = grundFuer(t, ziel);
			if (grund == null) {
				continue;
			}
			// Erst wenn es einen Grund gäbe, nachsehen, ob der Spieler das ganze Rennen im Clan war.
			switch (alleTageDabei(clan, p.getTag(), endeZeit)) {
				case JA -> liste.add(new Ergebnis(p, grund, t == null ? null : t[0], t == null ? 0 : t[1]));
				case NEIN -> nichtAlleTage.add(MessageUtil.unformat(p.getNameDB()));
				case UNBEKANNT -> unbekannt.add(MessageUtil.unformat(p.getNameDB()));
			}
		}

		StringBuilder sb = new StringBuilder();
		sb.append("**CW-Kickpunkte ").append(c.getNameDB()).append("** – Flussrennen bis ")
				.append(ende.format(java.time.format.DateTimeFormatter.ofPattern("dd.MM.yyyy"))).append("\n");
		sb.append(scharf ? "Vergeben:\n" : "**Probelauf – nichts vergeben.** So wäre es gewesen:\n");
		sb.append("Schiff nach Tag 3 im Ziel: ")
				.append(ziel == null ? "**unbekannt** (Bot hat Tag 3 nicht gesehen) → nur „nicht teilgenommen“ wird gewertet"
						: ziel ? "ja → Hürde " + SCHWELLE_3 : "nein → Hürde " + SCHWELLE_4)
				.append("\n");

		Map<String, Long> neu = new HashMap<>();
		java.util.Set<String> betroffen = new java.util.HashSet<>();
		if (liste.isEmpty()) {
			sb.append("- niemand unter der Hürde\n");
		}
		for (Ergebnis e : liste) {
			KickpointReason kr = new KickpointReason(e.grund(), clan);
			if (!kr.Exists()) {
				sb.append("- ").append(MessageUtil.unformat(e.spieler().getNameDB()))
						.append(": Grund fehlt in der Datenbank – nichts vergeben\n");
				continue;
			}
			sb.append("- ").append(MessageUtil.unformat(e.spieler().getNameDB())).append(": ")
					.append(e.punkte() == null || e.decks() == 0 ? "nicht teilgenommen" : e.punkte() + " Punkte")
					.append(" → ").append(kr.getAmount()).append(" KP");
			betroffen.add(e.spieler().getTag());
			if (scharf) {
				int id = kpadd.addKPtoDB(e.spieler().getTag(), Timestamp.from(Instant.now()), kr,
						Bot.getJda().getSelfUser().getId());
				sb.append(" (ID ").append(id).append(")");
			} else {
				neu.merge(e.spieler().getTag(), (long) kr.getAmount(), Long::sum);
			}
			sb.append("\n");
		}
		if (!abgemeldet.isEmpty()) {
			sb.append("Abgemeldet, übersprungen: ").append(String.join(", ", abgemeldet)).append("\n");
		}
		if (!nichtAlleTage.isEmpty()) {
			sb.append("Nicht alle Kampftage im Clan, kein KP: ").append(String.join(", ", nichtAlleTage)).append("\n");
		}
		if (!unbekannt.isEmpty()) {
			sb.append("Beitritt nicht feststellbar (Bot hat den Clan zum Rennbeginn nicht gesehen), kein KP: ")
					.append(String.join(", ", unbekannt)).append("\n");
		}

		long max = c.getMaxKickpoints() == null ? 0 : c.getMaxKickpoints();
		List<String> drueber = amMaximum(c, neu);
		sb.append("\n**Maximum (").append(max).append(" KP) erreicht").append(scharf ? "" : ", wenn vergeben")
				.append(":** ").append(drueber.isEmpty() ? "keiner – niemand muss gekickt werden." : String.join(", ", drueber));

		// Die Liste ohne Ping; gepingt wird Lenni nur, wenn jemand gekickt werden muss.
		Nachricht.sende(KANAL, sb.toString());
		String kick = kickMeldung(c.getNameDB(), amMaximum(c, neu, betroffen), max, scharf);
		if (kick != null) {
			Nachricht.sende(KANAL, kick, PING);
		}
	}

	/**
	 * Alle im Clan, deren aktive Kickpunkte (plus {@code neu}, die im Probelauf nur gedachten) das
	 * Maximum erreichen, als „Name (n KP)“.
	 */
	static List<String> amMaximum(Clan c, Map<String, Long> neu) {
		return amMaximum(c, neu, null);
	}

	/**
	 * Wie oben, aber Anführer/Vize/Admins nie, und mit {@code nur} != null nur diese Spieler (die in
	 * diesem Lauf einen KP bekommen haben): so wird Lenni nicht jede Woche für dieselben alten KP gepingt.
	 */
	static List<String> amMaximum(Clan c, Map<String, Long> neu, java.util.Set<String> nur) {
		long max = c.getMaxKickpoints() == null ? 0 : c.getMaxKickpoints();
		List<String> drueber = new ArrayList<>();
		if (max <= 0) {
			return drueber;
		}
		for (Player p : c.getPlayersDB()) {
			if (nur != null && !nur.contains(p.getTag())) {
				continue;
			}
			Player.RoleType rolle = p.getRole();
			if (rolle == Player.RoleType.LEADER || rolle == Player.RoleType.COLEADER || rolle == Player.RoleType.ADMIN
					|| p.isHiddenColeader()) {
				continue;
			}
			long summe = 0;
			for (Kickpoint kp : new Player(p.getTag()).getActiveKickpoints()) {
				summe += kp.getAmount();
			}
			summe += neu.getOrDefault(p.getTag(), 0L);
			if (summe >= max) {
				drueber.add(MessageUtil.unformat(p.getNameDB()) + " (" + summe + " KP)");
			}
		}
		return drueber;
	}

	/** Die Ping-Nachricht an Lenni, oder null, wenn niemand am Maximum ist. */
	static String kickMeldung(String clanName, List<String> drueber, long max, boolean scharf) {
		if (drueber.isEmpty()) {
			return null;
		}
		return "<@" + PING + "> " + (scharf ? "" : "(Probelauf, nichts vergeben) ") + "**" + clanName
				+ ": Maximum (" + max + " KP) erreicht" + (scharf ? "" : ", wenn vergeben") + " – bitte kicken:** "
				+ String.join(", ", drueber);
	}

	/** null = nichts. t = {fame, decksUsed} oder null, wenn nicht im Rennen. */
	static String grundFuer(int[] t, Boolean zielNachTag3) {
		if (t == null || t[1] == 0) {
			return GRUND_NICHT;
		}
		if (zielNachTag3 == null) {
			return null;
		}
		int schwelle = zielNachTag3 ? SCHWELLE_3 : SCHWELLE_4;
		if (t[0] < schwelle) {
			return zielNachTag3 ? GRUND_3 : GRUND_4;
		}
		return null;
	}

	private static String enc(String tag) {
		return URLEncoder.encode(tag, StandardCharsets.UTF_8);
	}
}
