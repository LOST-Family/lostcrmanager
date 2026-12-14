package util;

import java.io.File;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.sql.Array;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.json.JSONArray;
import org.json.JSONObject;

import datautil.APIUtil;
import datautil.ApiResponse;
import datautil.Connection;
import datautil.DBUtil;

/**
 * Wer war wann in welchem Clan? Weder die Datenbank (clan_members kennt kein Beitrittsdatum) noch die
 * CR-API (kein Beitrittsdatum, das Rennprotokoll nur Summen) sagen das. Deshalb schaut der Bot selbst
 * regelmäßig nach und führt daraus Zeiträume:
 *
 * <ul>
 * <li>Quelle „spiel“, Gruppe = Clan-Tag: die Mitglieder im Spiel (LOST, LOST 2), alle 20 min. Für die
 * CW-Kickpunkte (Lenni 14.12.2026: nur wer alle Tage des Flussrennens im Clan war).</li>
 * <li>Quelle „bot“, Gruppe „familie“: die Mitgliederliste des Bots in LOST oder LOST 2 (ein Wechsel
 * zwischen beiden bricht nichts ab). Für die Monats-Wins (nur wer den ganzen Monat dabei war). Beim
 * ersten Start aus den stündlichen League-Trophy-Listen nachgetragen, die bis Oktober 2026 zurückreichen.</li>
 * </ul>
 *
 * Ein Zeitraum läuft weiter, solange der Spieler in jeder Sichtung der Gruppe dabei ist – auch über eine
 * Lücke (Bot aus, API weg) hinweg, denn verglichen wird mit der jeweils letzten Sichtung. Ob jemand
 * durchgehend dabei war, beantwortet {@link #durchgehend}: nur „ja“, wenn es Sichtungen an beiden Enden
 * gibt; ohne Sichtung in der Nähe heißt es „unbekannt“ (dann vergibt keine Automatik etwas). Ebenso
 * „unbekannt“, wenn zwischen den beiden Enden irgendwo eine Lücke größer als {@code luecke} klafft – dort
 * könnte ein Austritt mit Wiedereintritt unbemerkt geblieben sein.
 */
public final class Mitgliedsverlauf {

	public static final String SPIEL = "spiel";
	public static final String BOT = "bot";
	public static final String FAMILIE = "familie";
	static final List<String> CLANS = CwKickpunkte.CLANS;
	/** Listen, die älter sind, werden beim Nachtragen nicht mehr gelesen. */
	static final Duration NACHTRAG_ZURUECK = Duration.ofDays(75);

	public enum Status {
		JA, NEIN, UNBEKANNT
	}

	private Mitgliedsverlauf() {
	}

	public static void tabellenAnlegen() {
		DBUtil.executeUpdate("CREATE TABLE IF NOT EXISTS mitglied_sichtung (quelle TEXT NOT NULL, gruppe TEXT NOT NULL, "
				+ "zeit TIMESTAMPTZ NOT NULL, anzahl INTEGER, PRIMARY KEY (quelle, gruppe, zeit))");
		DBUtil.executeUpdate("CREATE TABLE IF NOT EXISTS mitglied_verlauf (quelle TEXT NOT NULL, gruppe TEXT NOT NULL, "
				+ "player_tag TEXT NOT NULL, von TIMESTAMPTZ NOT NULL, bis TIMESTAMPTZ NOT NULL, "
				+ "PRIMARY KEY (quelle, gruppe, player_tag, von))");
		DBUtil.executeUpdate("CREATE INDEX IF NOT EXISTS mitglied_verlauf_bis ON mitglied_verlauf (quelle, gruppe, bis)");
	}

	/**
	 * Hält eine Sichtung fest: wer zum Zeitpunkt t in der Gruppe ist. Ein Statement, also atomar: wer
	 * schon in der vorigen Sichtung dabei war, dessen Zeitraum wächst bis t, alle anderen beginnen neu.
	 * Sichtungen müssen in zeitlicher Reihenfolge kommen; eine ältere als die letzte wird verworfen.
	 *
	 * @return false, wenn nichts geschrieben wurde (Fehler oder zu alt)
	 */
	public static synchronized boolean sichtung(String quelle, String gruppe, Instant t, Collection<String> tags) {
		Timestamp zeit = Timestamp.from(t);
		String sql = "WITH vorher AS (SELECT max(zeit) AS z FROM mitglied_sichtung WHERE quelle = ? AND gruppe = ?), "
				+ "weiter AS (UPDATE mitglied_verlauf v SET bis = ? FROM vorher WHERE vorher.z < ? "
				+ "  AND v.quelle = ? AND v.gruppe = ? AND v.bis = vorher.z AND v.player_tag = ANY(?) "
				+ "  RETURNING v.player_tag), "
				+ "neu AS (INSERT INTO mitglied_verlauf (quelle, gruppe, player_tag, von, bis) "
				+ "  SELECT ?, ?, t, ?, ? FROM unnest(?::text[]) AS t, vorher "
				+ "  WHERE (vorher.z IS NULL OR vorher.z < ?) AND t NOT IN (SELECT player_tag FROM weiter) "
				+ "  ON CONFLICT DO NOTHING) "
				+ "INSERT INTO mitglied_sichtung (quelle, gruppe, zeit, anzahl) SELECT ?, ?, ?, ? FROM vorher "
				+ "WHERE vorher.z IS NULL OR vorher.z < ? ON CONFLICT DO NOTHING";
		try (PreparedStatement ps = Connection.getConnection().prepareStatement(sql)) {
			Array feld = ps.getConnection().createArrayOf("text", new LinkedHashSet<>(tags).toArray());
			int i = 1;
			ps.setString(i++, quelle);
			ps.setString(i++, gruppe);
			ps.setTimestamp(i++, zeit);
			ps.setTimestamp(i++, zeit);
			ps.setString(i++, quelle);
			ps.setString(i++, gruppe);
			ps.setArray(i++, feld);
			ps.setString(i++, quelle);
			ps.setString(i++, gruppe);
			ps.setTimestamp(i++, zeit);
			ps.setTimestamp(i++, zeit);
			ps.setArray(i++, feld);
			ps.setTimestamp(i++, zeit);
			ps.setString(i++, quelle);
			ps.setString(i++, gruppe);
			ps.setTimestamp(i++, zeit);
			ps.setInt(i++, tags.size());
			ps.setTimestamp(i++, zeit);
			return ps.executeUpdate() == 1;
		} catch (SQLException e) {
			System.err.println("Mitgliedsverlauf: Sichtung " + quelle + "/" + gruppe + " nicht gespeichert: "
					+ e.getMessage());
			return false;
		}
	}

	/**
	 * War der Spieler von {@code von} bis {@code bis} durchgehend in der Gruppe?
	 *
	 * Maßgeblich ist die letzte Sichtung bis {@code von} und die letzte bis {@code bis}. Liegt eine davon
	 * mehr als {@code luecke} vor ihrem Zeitpunkt (oder fehlt), weiß der Bot es nicht: UNBEKANNT.
	 */
	public static Status durchgehend(String quelle, String gruppe, String tag, Instant von, Instant bis,
			Duration luecke) {
		return durchgehend(quelle, gruppe, tag, von, bis, luecke, luecke);
	}

	/** Wie oben, aber Lücken mitten im Zeitraum dürfen bis {@code lueckeMitte} groß sein. */
	public static Status durchgehend(String quelle, String gruppe, String tag, Instant von, Instant bis,
			Duration luecke, Duration lueckeMitte) {
		Instant sVon = letzteSichtung(quelle, gruppe, von);
		Instant sBis = letzteSichtung(quelle, gruppe, bis);
		if (sVon == null || sBis == null || sVon.isBefore(von.minus(luecke)) || sBis.isBefore(bis.minus(luecke))) {
			return Status.UNBEKANNT;
		}
		// Eine lange Lücke mitten im Zeitraum (Bot/API tagelang weg) kann einen Austritt verdecken, weil
		// ein Zeitraum über sie hinweg verlängert wird: dann lieber UNBEKANNT als ein falsches JA (Review 14.12.).
		if (groessteLuecke(quelle, gruppe, sVon, sBis).compareTo(lueckeMitte) > 0) {
			return Status.UNBEKANNT;
		}
		String sql = "SELECT count(*) FROM mitglied_verlauf WHERE quelle = ? AND gruppe = ? AND player_tag = ? "
				+ "AND von <= ? AND bis >= ?";
		try (PreparedStatement ps = Connection.getConnection().prepareStatement(sql)) {
			ps.setString(1, quelle);
			ps.setString(2, gruppe);
			ps.setString(3, tag);
			ps.setTimestamp(4, Timestamp.from(sVon));
			ps.setTimestamp(5, Timestamp.from(sBis));
			try (ResultSet rs = ps.executeQuery()) {
				rs.next();
				return rs.getLong(1) > 0 ? Status.JA : Status.NEIN;
			}
		} catch (SQLException e) {
			System.err.println("Mitgliedsverlauf: Abfrage für " + tag + " gescheitert: " + e.getMessage());
			return Status.UNBEKANNT;
		}
	}

	/** Größter Abstand zweier aufeinanderfolgender Sichtungen in [von, bis]; bei Fehler unendlich groß. */
	static Duration groessteLuecke(String quelle, String gruppe, Instant von, Instant bis) {
		String sql = "SELECT COALESCE(EXTRACT(EPOCH FROM max(zeit - davor)), 0) FROM (SELECT zeit, "
				+ "lag(zeit) OVER (ORDER BY zeit) AS davor FROM mitglied_sichtung WHERE quelle = ? AND gruppe = ? "
				+ "AND zeit >= ? AND zeit <= ?) x";
		try (PreparedStatement ps = Connection.getConnection().prepareStatement(sql)) {
			ps.setString(1, quelle);
			ps.setString(2, gruppe);
			ps.setTimestamp(3, Timestamp.from(von));
			ps.setTimestamp(4, Timestamp.from(bis));
			try (ResultSet rs = ps.executeQuery()) {
				rs.next();
				return Duration.ofMillis(Math.round(rs.getDouble(1) * 1000));
			}
		} catch (SQLException e) {
			System.err.println("Mitgliedsverlauf: Lückenprüfung gescheitert: " + e.getMessage());
			return Duration.ofDays(36500);
		}
	}

	/** Seit wann ist der Spieler (zuletzt durchgehend) in der Gruppe? null = in der letzten Sichtung nicht dabei. */
	public static Instant dabeiSeit(String quelle, String gruppe, String tag) {
		String sql = "SELECT v.von FROM mitglied_verlauf v WHERE v.quelle = ? AND v.gruppe = ? AND v.player_tag = ? "
				+ "AND v.bis = (SELECT max(zeit) FROM mitglied_sichtung s WHERE s.quelle = v.quelle AND s.gruppe = v.gruppe)";
		try (PreparedStatement ps = Connection.getConnection().prepareStatement(sql)) {
			ps.setString(1, quelle);
			ps.setString(2, gruppe);
			ps.setString(3, tag);
			try (ResultSet rs = ps.executeQuery()) {
				return rs.next() ? rs.getTimestamp(1).toInstant() : null;
			}
		} catch (SQLException e) {
			System.err.println("Mitgliedsverlauf: dabeiSeit für " + tag + " gescheitert: " + e.getMessage());
			return null;
		}
	}

	static Instant letzteSichtung(String quelle, String gruppe, Instant bis) {
		String sql = "SELECT max(zeit) FROM mitglied_sichtung WHERE quelle = ? AND gruppe = ? AND zeit <= ?";
		try (PreparedStatement ps = Connection.getConnection().prepareStatement(sql)) {
			ps.setString(1, quelle);
			ps.setString(2, gruppe);
			ps.setTimestamp(3, Timestamp.from(bis));
			try (ResultSet rs = ps.executeQuery()) {
				if (rs.next() && rs.getTimestamp(1) != null) {
					return rs.getTimestamp(1).toInstant();
				}
			}
		} catch (SQLException e) {
			System.err.println("Mitgliedsverlauf: letzte Sichtung " + quelle + "/" + gruppe + ": " + e.getMessage());
		}
		return null;
	}

	// ---------- Regelmäßiges Nachsehen ----------

	static volatile boolean nachgetragen = false;

	/** Alle 20 min aus dem Bot-Scheduler. */
	public static synchronized void pruefe(File listenOrdner) {
		if (!nachgetragen) {
			try {
				ausListenNachtragen(listenOrdner, Instant.now());
			} catch (RuntimeException e) {
				System.err.println("Mitgliedsverlauf: Nachtragen aus den Listen gescheitert: " + e);
			}
			nachgetragen = true;
		}
		Instant jetzt = Instant.now();
		for (String clan : CLANS) {
			try {
				List<String> tags = spielMitglieder(clan);
				if (tags != null) {
					sichtung(SPIEL, clan, jetzt, tags);
				}
			} catch (RuntimeException e) {
				System.err.println("Mitgliedsverlauf: Spiel-Mitglieder " + clan + " nicht lesbar: " + e);
			}
		}
		ArrayList<String> bot = DBUtil.getArrayListFromSQL(
				"SELECT player_tag FROM clan_members WHERE clan_tag = ANY(?::text[])", String.class,
				"{" + String.join(",", CLANS) + "}");
		if (!bot.isEmpty()) {
			sichtung(BOT, FAMILIE, jetzt, bot);
		}
		DBUtil.executeUpdate("DELETE FROM mitglied_verlauf WHERE bis < now() - interval '400 days'");
		DBUtil.executeUpdate("DELETE FROM mitglied_sichtung WHERE zeit < now() - interval '400 days'");
	}

	/** null = API nicht erreichbar (dann keine Sichtung, statt alle als „ausgetreten“ zu führen). */
	static List<String> spielMitglieder(String clan) {
		ApiResponse r = APIUtil.raw("GET", "/clans/" + URLEncoder.encode(clan, StandardCharsets.UTF_8) + "/members",
				Map.of(), null);
		if (r.status() != 200) {
			return null;
		}
		JSONArray items = new JSONObject(r.body()).optJSONArray("items");
		if (items == null) {
			return null;
		}
		List<String> tags = new ArrayList<>();
		for (int i = 0; i < items.length(); i++) {
			tags.add(items.getJSONObject(i).getString("tag"));
		}
		return tags;
	}

	/**
	 * Trägt die Bot-Mitgliedschaft (LOST/LOST 2) aus den League-Trophy-Listen nach, aber nur, wenn es
	 * für die Quelle „bot“ noch gar keine Sichtung gibt (also genau einmal, beim ersten Start).
	 *
	 * @return Zahl der eingelesenen Listen
	 */
	public static int ausListenNachtragen(File ordner, Instant jetzt) {
		if (letzteSichtung(BOT, FAMILIE, Instant.parse("9999-01-01T00:00:00Z")) != null) {
			return 0;
		}
		Map<String, String> clanNamen = new HashMap<>(); // Name → Tag
		for (String clan : CLANS) {
			String name = DBUtil.getValueFromSQL("SELECT name FROM clans WHERE tag = ?", String.class, clan);
			if (name != null) {
				clanNamen.put(name, clan);
			}
		}
		int n = 0;
		for (Map.Entry<Long, File> e : ListenDatei.alle(ordner).entrySet()) {
			Instant t = Instant.ofEpochMilli(e.getKey());
			if (t.isBefore(jetzt.minus(NACHTRAG_ZURUECK)) || t.isAfter(jetzt)) {
				continue;
			}
			Set<String> tags = new LinkedHashSet<>();
			try {
				for (ListenDatei.Eintrag en : ListenDatei.lies(e.getValue())) {
					if (en.clanName() != null && clanNamen.containsKey(en.clanName())) {
						tags.add(en.tag());
					}
				}
			} catch (Exception ex) {
				System.err.println("Mitgliedsverlauf: Liste " + e.getValue().getName() + " unlesbar: " + ex);
				continue;
			}
			if (!tags.isEmpty() && sichtung(BOT, FAMILIE, t, tags)) {
				n++;
			}
		}
		System.out.println("Mitgliedsverlauf: " + n + " League-Trophy-Listen als Bot-Mitgliedschaft nachgetragen.");
		return n;
	}
}
