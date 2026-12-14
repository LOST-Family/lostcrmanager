package util;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.json.JSONArray;
import org.json.JSONObject;

import datautil.APIUtil;
import datautil.ApiResponse;
import datautil.DBUtil;
import datawrapper.MemberSignoff;
import datawrapper.Player;

/**
 * Listen für LOST F2P + Pass (Wunsch Lenni, Freigabe Pixel 14.12.2026): Nach jedem Flussrennen mit
 * Ping an Kim in den Kanal 1400357849988861952: Liste 1 = genau die letzten zwei Rennen komplett
 * nicht gespielt (an keinem der 4 Kampftage), Liste 2 = die letzten drei. Keine Kickpunkte.
 *
 * „Nicht teilgenommen“ = im Rennprotokoll (riverracelog) mit 0 Decks geführt. Das Protokoll führt
 * alle, die zum Rennende im Clan waren, auch mit 0 Decks (geprüft 14.12.2026). Wer in einem der
 * beiden Rennen gar nicht geführt ist, war da nicht im Clan und zählt nicht. Nur wer jetzt noch
 * im Clan ist; Abgemeldete, Anführer und Vize werden übersprungen. Ist niemand betroffen, wird nichts gepostet.
 */
public final class NichtTeilnahmeListe {

	static final String CLAN = "#GJUCUUCU"; // LOST F2P + Pass
	static final String KANAL = "1400357849988861952";
	static final String PING = "700332886468853790"; // Kim (Kimistlo)
	static final int HOECHSTENS_TAGE_ALT = 2;

	private NichtTeilnahmeListe() {
	}

	public static void tabelleAnlegen() {
		DBUtil.executeUpdate("CREATE TABLE IF NOT EXISTS nicht_teilnahme_liste (clan_tag TEXT NOT NULL, "
				+ "rennen_ende DATE NOT NULL, gepostet TIMESTAMPTZ NOT NULL DEFAULT now(), anzahl INT, "
				+ "PRIMARY KEY (clan_tag, rennen_ende))");
	}

	/** Stündlich aus dem Bot-Scheduler. */
	public static synchronized void pruefe() {
		try {
			pruefeClan();
		} catch (VirtualMachineError e) {
			throw e;
		} catch (Throwable e) {
			System.err.println("Nicht-Teilnahme-Liste: fehlgeschlagen: " + e);
			e.printStackTrace();
		}
	}

	static void pruefeClan() {
		String c = URLEncoder.encode(CLAN, StandardCharsets.UTF_8);
		ApiResponse r = APIUtil.raw("GET", "/clans/" + c + "/riverracelog", Map.of("limit", "3"), null);
		if (r.status() != 200) {
			return;
		}
		JSONArray items = new JSONObject(r.body()).optJSONArray("items");
		if (items == null || items.length() < 2) {
			return;
		}
		String erstellt = items.getJSONObject(0).getString("createdDate");
		LocalDate ende = LocalDate.parse(erstellt.substring(0, 8), DateTimeFormatter.BASIC_ISO_DATE);
		if (ende.isBefore(LocalDate.now(ZoneOffset.UTC).minusDays(HOECHSTENS_TAGE_ALT))) {
			return;
		}
		Boolean schon = DBUtil.getValueFromSQL("SELECT da FROM (SELECT count(*) > 0 AS da FROM nicht_teilnahme_liste "
				+ "WHERE clan_tag = ? AND rennen_ende = ?) x", Boolean.class, CLAN, java.sql.Date.valueOf(ende));
		if (Boolean.TRUE.equals(schon)) {
			return;
		}
		ApiResponse m = APIUtil.raw("GET", "/clans/" + c + "/members", Map.of(), null);
		if (m.status() != 200) {
			return;
		}
		Map<String, String> mitglieder = new HashMap<>();
		for (Object o : new JSONObject(m.body()).getJSONArray("items")) {
			JSONObject p = (JSONObject) o;
			mitglieder.put(p.getString("tag"), p.optString("name", p.getString("tag")));
		}

		Map<String, Integer> drittes = items.length() >= 3 ? teilnehmer(items.getJSONObject(2)) : Map.of();
		List<String> treffer = zweimalNicht(teilnehmer(items.getJSONObject(0)), teilnehmer(items.getJSONObject(1)),
				mitglieder.keySet());
		List<String> namen = new ArrayList<>(); // genau zweimal
		List<String> dreimal = new ArrayList<>(); // dreimal (oder öfter)
		List<String> abgemeldet = new ArrayList<>();
		for (String tag : treffer) {
			// Anführer und Vize (auch versteckte) nicht (Lenni 14.12.2026: „vize kannst du gerne weglassen“).
			Player pl = new Player(tag);
			Player.RoleType rolle = pl.getRole();
			if (rolle == Player.RoleType.LEADER || rolle == Player.RoleType.COLEADER || pl.isHiddenColeader()) {
				continue;
			}
			String name = MessageUtil.unformat(mitglieder.get(tag)) + " (" + tag + ")";
			if (MemberSignoff.isSignedOff(tag)) {
				abgemeldet.add(name);
			} else if (Integer.valueOf(0).equals(drittes.get(tag))) {
				dreimal.add(name);
			} else {
				namen.add(name);
			}
		}

		// Erst merken, dann posten: lieber einmal zu wenig als doppelt.
		int n = DBUtil.executeUpdateZaehle("INSERT INTO nicht_teilnahme_liste (clan_tag, rennen_ende, anzahl) "
				+ "VALUES (?, ?, ?) ON CONFLICT DO NOTHING", CLAN, java.sql.Date.valueOf(ende), namen.size() + dreimal.size());
		if (n != 1 || namen.isEmpty() && dreimal.isEmpty()) {
			return;
		}
		Nachricht.sende(KANAL, text(namen, dreimal, abgemeldet, ende), PING);
	}

	static String text(List<String> namen, List<String> dreimal, List<String> abgemeldet, LocalDate ende) {
		StringBuilder sb = new StringBuilder();
		sb.append("<@").append(PING).append("> **LOST F2P + Pass – CW hintereinander komplett nicht gespielt** ")
				.append("(an keinem der 4 Kampftage ein Deck, Flussrennen bis ")
				.append(ende.format(DateTimeFormatter.ofPattern("dd.MM.yyyy"))).append(" und davor)\n");
		sb.append("\n**Liste 1 – zwei CWs hintereinander:**\n");
		if (namen.isEmpty()) {
			sb.append("- niemand\n");
		}
		for (String s : namen) {
			sb.append("- ").append(s).append("\n");
		}
		sb.append("\n**Liste 2 – drei CWs hintereinander:**\n");
		if (dreimal.isEmpty()) {
			sb.append("- niemand\n");
		}
		for (String s : dreimal) {
			sb.append("- ").append(s).append("\n");
		}
		if (!abgemeldet.isEmpty()) {
			sb.append("Abgemeldet, nicht aufgeführt: ").append(String.join(", ", abgemeldet)).append("\n");
		}
		return sb.toString();
	}

	/** Tag → gespielte Decks des Clans in einem Rennen aus dem riverracelog. */
	static Map<String, Integer> teilnehmer(JSONObject rennen) {
		Map<String, Integer> t = new HashMap<>();
		for (Object o : rennen.getJSONArray("standings")) {
			JSONObject clan = ((JSONObject) o).getJSONObject("clan");
			if (!CLAN.equals(clan.optString("tag"))) {
				continue;
			}
			for (Object q : clan.optJSONArray("participants") == null ? new JSONArray() : clan.getJSONArray("participants")) {
				JSONObject p = (JSONObject) q;
				t.put(p.getString("tag"), p.optInt("decksUsed", 0));
			}
		}
		return t;
	}

	/** Wer in beiden Rennen mit 0 Decks geführt ist und jetzt noch im Clan steht, in Reihenfolge des letzten Rennens. */
	static List<String> zweimalNicht(Map<String, Integer> letztes, Map<String, Integer> davor, Set<String> imClan) {
		List<String> aus = new ArrayList<>();
		Set<String> gesehen = new HashSet<>();
		for (Map.Entry<String, Integer> e : letztes.entrySet()) {
			String tag = e.getKey();
			if (e.getValue() == 0 && Integer.valueOf(0).equals(davor.get(tag)) && imClan.contains(tag) && gesehen.add(tag)) {
				aus.add(tag);
			}
		}
		aus.sort(null);
		return aus;
	}
}
