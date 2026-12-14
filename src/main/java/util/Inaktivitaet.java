package util;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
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

import commands.kickpoints.kpadd;
import datautil.APIUtil;
import datautil.ApiResponse;
import datautil.DBUtil;
import datawrapper.Clan;
import datawrapper.KickpointReason;
import datawrapper.MemberSignoff;
import datawrapper.Player;
import lostcrmanager.Bot;

/**
 * Inaktivitäts-Kickpunkte für LOST und LOST 2 (Wunsch Lenni 14.12.2026, Freigabe Pixel „ja bast“).
 *
 * Stündlich: Wer laut API (Mitgliederliste, Feld lastSeen) länger als 7 Tage offline ist, bekommt
 * einmal je Inaktivitätsphase den Grund „Inaktivitätsbadge (Gelb)“ (9 KP). Eine Phase ist ein
 * lastSeen-Wert: Kommt der Spieler zurück und ist danach wieder 7 Tage weg, ist das eine neue Phase.
 * - Anführer, Vize (auch versteckte) und Bot-Admins nie; Älteste wie normale Spieler (Lenni).
 * - Abgemeldete nie; nach einer Abmeldung zählt die Offline-Zeit erst ab deren Ende.
 * - Nur wer in der Bot-Mitgliederliste des Clans steht und im Spiel-Clan ist (sonst kein lastSeen).
 *
 * Solange automatik_einstellungen inaktiv/scharf nicht „true“ ist: Probelauf, nur posten, wer
 * KP bekommen hätte. Die Liste geht ohne Ping in den Kanal; Lenni wird nur gepingt, wenn jemand
 * dadurch das Maximum erreicht und gekickt werden muss (wie bei den CW-Kickpunkten).
 */
public final class Inaktivitaet {

	static final String BEREICH = "inaktiv";
	static final String GRUND = "Inaktivitätsbadge (Gelb)";

	private Inaktivitaet() {
	}

	public static void tabellenAnlegen() {
		DBUtil.executeUpdate("CREATE TABLE IF NOT EXISTS inaktiv_kp (player_tag TEXT NOT NULL, last_seen TIMESTAMPTZ NOT NULL, "
				+ "scharf BOOLEAN NOT NULL, clan_tag TEXT, erfasst TIMESTAMPTZ DEFAULT now(), kp_id INTEGER, "
				+ "PRIMARY KEY (player_tag, last_seen, scharf))");
	}

	/** Stündlich aus dem Bot-Scheduler. */
	public static synchronized void pruefe() {
		for (String clan : CwKickpunkte.CLANS) {
			try {
				pruefeClan(clan);
			} catch (VirtualMachineError e) {
				throw e;
			} catch (Throwable e) {
				System.err.println("Inaktivität: Prüfung für " + clan + " fehlgeschlagen: " + e);
				e.printStackTrace();
			}
		}
	}

	/** API-Zeit „20261214T195900.000Z“ → Instant, oder null. */
	static Instant zeit(String s) {
		if (s == null || s.length() < 15) {
			return null;
		}
		try {
			return LocalDateTime.parse(s.substring(0, 15), DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss"))
					.toInstant(ZoneOffset.UTC);
		} catch (RuntimeException e) {
			return null;
		}
	}

	/**
	 * Ist der Spieler lange genug offline? Gezählt wird ab dem späteren von lastSeen und dem Ende
	 * der letzten (abgelaufenen) Abmeldung.
	 */
	static boolean faellig(Instant lastSeen, Instant abmeldungEnde, Instant jetzt, int tage) {
		if (lastSeen == null) {
			return false;
		}
		Instant ab = abmeldungEnde != null && abmeldungEnde.isAfter(lastSeen) ? abmeldungEnde : lastSeen;
		return !Duration.between(ab, jetzt).minusDays(tage).isNegative();
	}

	static long tageOffline(Instant lastSeen, Instant jetzt) {
		return Duration.between(lastSeen, jetzt).toDays();
	}

	private static void pruefeClan(String clan) {
		ApiResponse r = APIUtil.raw("GET", "/clans/" + URLEncoder.encode(clan, StandardCharsets.UTF_8) + "/members",
				Map.of(), null);
		if (r.status() != 200) {
			return;
		}
		JSONArray items = new JSONObject(r.body()).optJSONArray("items");
		if (items == null) {
			return;
		}
		Map<String, Instant> zuletzt = new HashMap<>();
		for (Object o : items) {
			JSONObject m = (JSONObject) o;
			Instant t = zeit(m.optString("lastSeen", null));
			if (t != null) {
				zuletzt.put(m.getString("tag"), t);
			}
		}

		boolean scharf = Einstellungen.an(BEREICH, "scharf", false);
		int tage = Einstellungen.zahl(BEREICH, "tage", 7);
		Instant jetzt = Instant.now();
		Clan c = new Clan(clan);
		KickpointReason kr = new KickpointReason(GRUND, clan);

		List<String> zeilen = new ArrayList<>();
		Map<String, Long> neu = new HashMap<>();
		Set<String> betroffen = new HashSet<>();
		for (Player p : c.getPlayersDB()) {
			Player.RoleType rolle = p.getRole();
			if (rolle == Player.RoleType.LEADER || rolle == Player.RoleType.COLEADER || rolle == Player.RoleType.ADMIN
					|| p.isHiddenColeader()) {
				continue;
			}
			Instant last = zuletzt.get(p.getTag());
			if (last == null || MemberSignoff.isSignedOff(p.getTag())) {
				continue;
			}
			Timestamp abm = DBUtil.getValueFromSQL("SELECT ende FROM (SELECT max(end_date) AS ende FROM member_signoffs "
					+ "WHERE player_tag = ? AND end_date <= now()) x", Timestamp.class, p.getTag());
			if (!faellig(last, abm == null ? null : abm.toInstant(), jetzt, tage)) {
				continue;
			}
			if (!kr.Exists()) {
				System.err.println("Inaktivität: Grund „" + GRUND + "“ fehlt für " + clan);
				return;
			}
			// Erst merken, dann vergeben: je Phase höchstens einmal, lieber einmal zu wenig als doppelt.
			int n = DBUtil.executeUpdateZaehle("INSERT INTO inaktiv_kp (player_tag, last_seen, scharf, clan_tag) "
					+ "VALUES (?, ?, ?, ?) ON CONFLICT DO NOTHING", p.getTag(), Timestamp.from(last), scharf, clan);
			if (n != 1) {
				continue;
			}
			StringBuilder z = new StringBuilder("- ").append(MessageUtil.unformat(p.getNameDB())).append(": seit ")
					.append(tageOffline(last, jetzt)).append(" Tagen offline → ").append(kr.getAmount()).append(" KP");
			betroffen.add(p.getTag());
			if (scharf) {
				int id = kpadd.addKPtoDB(p.getTag(), Timestamp.from(jetzt), kr, Bot.getJda().getSelfUser().getId());
				DBUtil.executeUpdate("UPDATE inaktiv_kp SET kp_id = ? WHERE player_tag = ? AND last_seen = ? AND scharf",
						id, p.getTag(), Timestamp.from(last));
				z.append(" (ID ").append(id).append(")");
			} else {
				neu.merge(p.getTag(), (long) kr.getAmount(), Long::sum);
			}
			zeilen.add(z.toString());
		}
		if (zeilen.isEmpty()) {
			return;
		}

		StringBuilder sb = new StringBuilder("**Inaktivitäts-Kickpunkte ").append(c.getNameDB()).append("** – über ")
				.append(tage).append(" Tage offline\n")
				.append(scharf ? "Vergeben:\n" : "**Probelauf – nichts vergeben.** So wäre es gewesen:\n");
		sb.append(String.join("\n", zeilen));
		Nachricht.sende(CwKickpunkte.KANAL, sb.toString());
		long max = c.getMaxKickpoints() == null ? 0 : c.getMaxKickpoints();
		String kick = CwKickpunkte.kickMeldung(c.getNameDB(), CwKickpunkte.amMaximum(c, neu, betroffen), max, scharf);
		if (kick != null) {
			Nachricht.sende(CwKickpunkte.KANAL, kick, CwKickpunkte.PING);
		}
	}
}
