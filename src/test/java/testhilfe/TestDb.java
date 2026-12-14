package testhilfe;

import java.sql.SQLException;
import java.sql.Statement;

import org.junit.jupiter.api.Assumptions;

import datautil.Connection;

/**
 * Wegwerf-Datenbank für Tests. Nur aktiv, wenn CRTEST_DB_URL, CRTEST_DB_USER und
 * CRTEST_DB_PASSWORD gesetzt sind – sonst überspringen sich die Tests selbst.
 *
 * Schutz gegen Verwechslung: der Datenbankname muss „crtests“ enthalten, sonst
 * bricht der Test ab, bevor er etwas schreibt (die echte Datenbank heißt cr_app).
 */
public final class TestDb {

	private static final String[] TABELLEN = { "clan_members", "clan_settings", "clans", "kickpoint_reasons",
			"kickpoints", "member_signoffs", "player_wins", "players", "reminders", "trackchannels", "users" };

	private TestDb() {
	}

	/** Verbindet die Bot-Klassen mit der Wegwerf-DB oder überspringt den Test. */
	public static void verbinde() {
		String url = System.getenv("CRTEST_DB_URL");
		String user = System.getenv("CRTEST_DB_USER");
		String pw = System.getenv("CRTEST_DB_PASSWORD");
		Assumptions.assumeTrue(url != null && !url.isBlank() && user != null && pw != null,
				"CRTEST_DB_URL/USER/PASSWORD nicht gesetzt – Datenbank-Test übersprungen");
		String dbName = url.replaceFirst("^.*/", "").replaceFirst("\\?.*$", "");
		if (!dbName.contains("crtests")) {
			throw new IllegalStateException("Testdatenbank muss „crtests“ im Namen tragen, ist: " + dbName);
		}
		Connection.url = url;
		Connection.user = user;
		Connection.password = pw;
	}

	/** Leert alle Tabellen (nur in der Wegwerf-DB, siehe {@link #verbinde()}). */
	public static void leeren() {
		verbinde();
		sql("TRUNCATE " + String.join(", ", TABELLEN));
	}

	public static void sql(String sql, Object... params) {
		try (var ps = Connection.getConnection().prepareStatement(sql)) {
			for (int i = 0; i < params.length; i++) {
				ps.setObject(i + 1, params[i]);
			}
			ps.execute();
		} catch (SQLException e) {
			throw new IllegalStateException(sql + ": " + e.getMessage(), e);
		}
	}

	public static long zahl(String sql, Object... params) {
		try (var ps = Connection.getConnection().prepareStatement(sql)) {
			for (int i = 0; i < params.length; i++) {
				ps.setObject(i + 1, params[i]);
			}
			try (var rs = ps.executeQuery()) {
				rs.next();
				return rs.getLong(1);
			}
		} catch (SQLException e) {
			throw new IllegalStateException(sql + ": " + e.getMessage(), e);
		}
	}

	public static String text(String sql, Object... params) {
		try (var ps = Connection.getConnection().prepareStatement(sql)) {
			for (int i = 0; i < params.length; i++) {
				ps.setObject(i + 1, params[i]);
			}
			try (var rs = ps.executeQuery()) {
				return rs.next() ? rs.getString(1) : null;
			}
		} catch (SQLException e) {
			throw new IllegalStateException(sql + ": " + e.getMessage(), e);
		}
	}

	// ---- Bausteine für Testdaten ----

	public static void clan(String tag, String name, long index) {
		sql("INSERT INTO clans (tag, name, index, member_roleid) VALUES (?, ?, ?, ?)", tag, name, index,
				"9" + Math.abs(tag.hashCode()));
	}

	public static void nutzer(String discordId, boolean admin) {
		sql("INSERT INTO users (discord_id, is_admin) VALUES (?, ?)", discordId, admin);
	}

	public static void spieler(String tag, String discordId, String name) {
		sql("INSERT INTO players (cr_tag, discord_id, name) VALUES (?, ?, ?)", tag, discordId, name);
	}

	public static void mitglied(String tag, String clan, String rolle) {
		sql("INSERT INTO clan_members (player_tag, clan_tag, clan_role) VALUES (?, ?, ?)", tag, clan, rolle);
	}

	public static void clanEinstellung(String clan, long maxKp, int tage) {
		sql("INSERT INTO clan_settings (clan_tag, max_kickpoints, kickpoints_expire_after_days) VALUES (?, ?, ?)",
				clan, maxKp, tage);
	}
}
