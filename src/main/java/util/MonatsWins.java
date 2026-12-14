package util;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.Month;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.TextStyle;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import commands.kickpoints.kpadd;
import datautil.Connection;
import datautil.DBUtil;
import datawrapper.Clan;
import datawrapper.KickpointReason;
import datawrapper.Player;
import lostcrmanager.Bot;

/**
 * Automatische Monats-Wins-Auswertung für LOST und LOST 2 (Wunsch Lenni 13.12.2026, Pixel „jo“).
 *
 * Am letzten Tag des Monats um 23:59:59 (Berlin) bekommt jeder in LOST und LOST 2 mit weniger als
 * 80 Monats-Wins (gerechnet wie /wins) den Grund „Monats-Wins &lt; 80“. Ausgenommen:
 * <ul>
 * <li>Anführer, Vize (auch versteckte) und Admins,</li>
 * <li>wer nicht den ganzen Kalendermonat in LOST oder LOST 2 war (Bot-Mitgliederliste,
 * {@link Mitgliedsverlauf}; ein Wechsel zwischen den beiden zählt nicht als Lücke),</li>
 * <li>wer in /wins das gelbe Ausrufezeichen hätte (Startdaten nicht vom Monatsanfang),</li>
 * <li>wer im Monat abgemeldet war, und wessen Wins die API nicht liefert.</li>
 * </ul>
 *
 * Schalter (Tabelle automatik_einstellungen, Bereich „monatswins“): scharf (Vorgabe false = Probelauf,
 * Liste mit Ping an Lenni, nichts vergeben), schwelle (80), grund („Monats-Wins &lt; 80“). Scharf geht die
 * Liste ohne Ping in den Kanal, Lenni wird nur gepingt, wenn jemand das Maximum erreicht.
 *
 * Läuft der Bot um 23:59:59 nicht, holt die stündliche Prüfung am 1./2. den Vormonat aus den
 * gespeicherten Monatsanfangs-Wins nach.
 */
public final class MonatsWins {

	public static final String BEREICH = "monatswins";
	static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");
	static final List<String> CLANS = CwKickpunkte.CLANS;
	/** Frühester Monat, der ausgewertet wird (keine Nachträge aus der Zeit vor der Automatik). */
	static final YearMonth AB = YearMonth.of(2026, 12);
	/** Mitgliedschaft: Sichtung spätestens so lange nach Monatsbeginn (Listen kommen stündlich um :21). */
	static final Duration NACHFRIST_BEGINN = Duration.ofMinutes(90);
	static final Duration LUECKE = Duration.ofHours(6);
	/**
	 * Lücke mitten im Monat (Bot aus): bis 24 h gilt die Mitgliedschaft als durchgehend. Am 01.12.2026 fehlten
	 * wegen des Plattenumbaus 7¾ h; ein Austritt mit Wiedereintritt darin wäre ohnehin fast der ganze Monat.
	 */
	static final Duration LUECKE_MITTE = Duration.ofHours(24);

	private static final ScheduledExecutorService TAKT = Executors.newSingleThreadScheduledExecutor(r -> {
		Thread t = new Thread(r, "monatswins-takt");
		t.setDaemon(true);
		return t;
	});

	private MonatsWins() {
	}

	public static void tabellenAnlegen() {
		DBUtil.executeUpdate("CREATE TABLE IF NOT EXISTS monatswins_auswertung (clan_tag TEXT NOT NULL, monat TEXT NOT NULL, "
				+ "ausgewertet TIMESTAMPTZ, scharf BOOLEAN, PRIMARY KEY (clan_tag, monat))");
	}

	// ---------- Zeitplan ----------

	/** Letzter Tag des Monats von {@code jetzt}, 23:59:59 Berlin – oder der des Folgemonats, wenn schon vorbei. */
	static ZonedDateTime naechsterTermin(ZonedDateTime jetzt) {
		ZonedDateTime j = jetzt.withZoneSameInstant(BERLIN);
		YearMonth m = YearMonth.from(j);
		ZonedDateTime t = m.atEndOfMonth().atTime(23, 59, 59).atZone(BERLIN);
		if (!t.isAfter(j)) {
			t = m.plusMonths(1).atEndOfMonth().atTime(23, 59, 59).atZone(BERLIN);
		}
		return t;
	}

	/** Startet den Takt: Termin am Monatsende plus stündliches Nachholen. */
	public static void starte() {
		tabellenAnlegen();
		plane();
		TAKT.scheduleAtFixedRate(() -> {
			try {
				nachholen(ZonedDateTime.now(BERLIN));
			} catch (Throwable e) {
				System.err.println("Monats-Wins: Nachholen gescheitert: " + e);
			}
		}, 7, 60, TimeUnit.MINUTES);
	}

	private static void plane() {
		ZonedDateTime termin = naechsterTermin(ZonedDateTime.now(BERLIN));
		long ms = Duration.between(ZonedDateTime.now(BERLIN), termin).toMillis();
		System.out.println("Monats-Wins: nächste Auswertung " + termin + " (in " + ms / 60000 + " min)");
		TAKT.schedule(() -> {
			try {
				YearMonth monat = YearMonth.from(termin);
				for (String clan : CLANS) {
					try {
						auswerten(clan, monat, true);
					} catch (Throwable e) {
						System.err.println("Monats-Wins: Auswertung " + clan + " gescheitert: " + e);
						e.printStackTrace();
					}
				}
			} finally {
				// Nicht vor 00:00:01 neu planen, sonst findet naechsterTermin denselben Termin noch einmal.
				TAKT.schedule(MonatsWins::plane, 5, TimeUnit.SECONDS);
			}
		}, Math.max(ms, 0), TimeUnit.MILLISECONDS);
	}

	/**
	 * Am 1./2. eines Monats: Vormonat nachholen, falls der Termin verpasst wurde. Gewartet wird, bis
	 * für die meisten Spieler der neue Monatsanfang gespeichert ist (stündlicher Lauf am 1.), spätestens
	 * bis zum 2. um 12 Uhr.
	 */
	static void nachholen(ZonedDateTime jetzt) {
		int tag = jetzt.getDayOfMonth();
		if (tag > 2) {
			return;
		}
		YearMonth vormonat = YearMonth.from(jetzt).minusMonths(1);
		if (vormonat.isBefore(AB)) {
			return;
		}
		for (String clan : CLANS) {
			if (istAusgewertet(clan, vormonat)) {
				continue;
			}
			boolean spaet = tag == 2 && jetzt.getHour() >= 12;
			if (!spaet && anteilMitEnddaten(clan, vormonat) < 0.8) {
				continue;
			}
			System.out.println("Monats-Wins: hole " + vormonat + " für " + clan + " nach.");
			auswerten(clan, vormonat, false);
		}
	}

	static boolean istAusgewertet(String clan, YearMonth monat) {
		Boolean b = DBUtil.getValueFromSQL("SELECT fertig FROM (SELECT ausgewertet IS NOT NULL AS fertig "
				+ "FROM monatswins_auswertung WHERE clan_tag = ? AND monat = ?) x", Boolean.class, clan, monat.toString());
		return Boolean.TRUE.equals(b);
	}

	private static double anteilMitEnddaten(String clan, YearMonth monat) {
		ZonedDateTime ende = monat.plusMonths(1).atDay(1).atStartOfDay(BERLIN);
		String sql = "SELECT count(*) AS alle, count(w.player_tag) AS mit FROM clan_members m LEFT JOIN LATERAL "
				+ "(SELECT player_tag FROM player_wins WHERE player_tag = m.player_tag AND recorded_at >= ? LIMIT 1) w ON true "
				+ "WHERE m.clan_tag = ?";
		try (PreparedStatement ps = Connection.getConnection().prepareStatement(sql)) {
			ps.setObject(1, ende.toOffsetDateTime());
			ps.setString(2, clan);
			try (ResultSet rs = ps.executeQuery()) {
				rs.next();
				long alle = rs.getLong(1);
				return alle == 0 ? 0.0 : (double) rs.getLong(2) / alle;
			}
		} catch (SQLException e) {
			System.err.println("Monats-Wins: Enddaten nicht zählbar: " + e.getMessage());
			return 0;
		}
	}

	// ---------- Bewertung eines Spielers (ohne Datenbank, getestet) ----------

	public enum Urteil {
		FUEHRUNG, ABGEMELDET, NICHT_GANZER_MONAT, MITGLIEDSCHAFT_UNBEKANNT, WARNUNG, KEINE_DATEN, GENUG, KICKPUNKT
	}

	/** Die Wins-Rechnung eines Spielers. wins null = nicht ermittelbar. */
	public record Wins(Integer wins, boolean warnung) {
	}

	static Urteil urteile(boolean fuehrung, boolean abgemeldet, Mitgliedsverlauf.Status ganzerMonat, Wins w,
			int schwelle) {
		if (fuehrung) {
			return Urteil.FUEHRUNG;
		}
		if (abgemeldet) {
			return Urteil.ABGEMELDET;
		}
		if (ganzerMonat == Mitgliedsverlauf.Status.NEIN) {
			return Urteil.NICHT_GANZER_MONAT;
		}
		if (ganzerMonat == Mitgliedsverlauf.Status.UNBEKANNT) {
			return Urteil.MITGLIEDSCHAFT_UNBEKANNT;
		}
		// Warnung vor „keine Daten“: ohne Eintrag ab Monatsanfang zeigt /wins 0 mit Ausrufezeichen.
		if (w != null && w.warnung()) {
			return Urteil.WARNUNG;
		}
		if (w == null || w.wins() == null) {
			return Urteil.KEINE_DATEN;
		}
		return w.wins() < schwelle ? Urteil.KICKPUNKT : Urteil.GENUG;
	}

	/**
	 * Monats-Wins wie /wins (Player.getMonthlyWins): laufender Monat = API-Wins minus erster Eintrag ab
	 * Monatsanfang, Warnung, wenn der nicht vom 1. ist; vergangener Monat = Eintrag ab Folgemonat minus
	 * Eintrag ab Monatsanfang, Warnung, wenn einer nicht vom jeweiligen 1. ist.
	 */
	static Wins rechne(Player p, YearMonth monat, boolean laufend) {
		ZonedDateTime start = monat.atDay(1).atStartOfDay(BERLIN);
		ZonedDateTime naechster = monat.plusMonths(1).atDay(1).atStartOfDay(BERLIN);
		Player.WinsRecord a = p.getWinsAtOrAfter(start);
		if (a == null) {
			return new Wins(null, true);
		}
		if (laufend) {
			Integer jetzt;
			try {
				jetzt = p.getWinsAPI();
			} catch (RuntimeException e) {
				jetzt = null;
			}
			if (jetzt == null) {
				return new Wins(null, false);
			}
			return new Wins(Math.max(jetzt - a.wins, 0), !p.isStartOfMonth(a.recordedAt, start));
		}
		Player.WinsRecord b = p.getWinsAtOrAfter(naechster);
		if (b == null) {
			return new Wins(null, false);
		}
		boolean warn = !p.isStartOfMonth(a.recordedAt, start) || !p.isStartOfMonth(b.recordedAt, naechster);
		return new Wins(b.wins - a.wins, warn);
	}

	static boolean imMonatAbgemeldet(String tag, YearMonth monat) {
		// member_signoffs: UTC-Wanduhr ohne Zone (doku/bots.md) – also UTC-Grenzen des Berliner Monats.
		Timestamp von = Timestamp.valueOf(monat.atDay(1).atStartOfDay(BERLIN).withZoneSameInstant(ZoneId.of("UTC"))
				.toLocalDateTime());
		Timestamp bis = Timestamp.valueOf(monat.plusMonths(1).atDay(1).atStartOfDay(BERLIN)
				.withZoneSameInstant(ZoneId.of("UTC")).toLocalDateTime());
		String sql = "SELECT count(*) FROM member_signoffs WHERE player_tag = ? AND start_date < ? "
				+ "AND (end_date IS NULL OR end_date > ?)";
		try (PreparedStatement ps = Connection.getConnection().prepareStatement(sql)) {
			ps.setString(1, tag);
			ps.setTimestamp(2, bis);
			ps.setTimestamp(3, von);
			try (ResultSet rs = ps.executeQuery()) {
				rs.next();
				return rs.getLong(1) > 0;
			}
		} catch (SQLException e) {
			System.err.println("Monats-Wins: Abmeldungen von " + tag + " nicht lesbar: " + e.getMessage());
			return false;
		}
	}

	// ---------- Auswertung ----------

	/**
	 * Wertet einen Clan für einen Monat aus, genau einmal (erst markieren, dann vergeben).
	 *
	 * @param laufend true = Termin 23:59:59 (Wins live von der API), false = Nachholen aus der Datenbank
	 * @return der gepostete Text, oder null, wenn schon ausgewertet oder (zum Termin) die API für zu viele ausfiel
	 */
	public static String auswerten(String clan, YearMonth monat, boolean laufend) {
		boolean scharf = Einstellungen.an(BEREICH, "scharf", false);
		int schwelle = Einstellungen.zahl(BEREICH, "schwelle", 80);
		String grundName = Einstellungen.text(BEREICH, "grund", "Monats-Wins < 80");
		int n = DBUtil.executeUpdateZaehle("INSERT INTO monatswins_auswertung (clan_tag, monat, ausgewertet, scharf) "
				+ "VALUES (?, ?, now(), ?) ON CONFLICT (clan_tag, monat) DO UPDATE SET ausgewertet = now(), "
				+ "scharf = EXCLUDED.scharf WHERE monatswins_auswertung.ausgewertet IS NULL", clan, monat.toString(),
				scharf);
		if (n != 1) {
			return null;
		}
		try {
			String text = auswertenText(clan, monat, laufend, scharf, schwelle, grundName);
			if (text == null) {
				// API zum Termin gestört: Markierung zurücknehmen, nachholen() rechnet am 1./2. aus der DB.
				DBUtil.executeUpdate("UPDATE monatswins_auswertung SET ausgewertet = NULL WHERE clan_tag = ? AND monat = ?",
						clan, monat.toString());
				System.err.println("Monats-Wins: " + monat + " für " + clan
						+ ": zu viele Wins nicht abrufbar, nichts vergeben – wird aus der Datenbank nachgeholt.");
			}
			return text;
		} catch (RuntimeException | Error e) {
			if (e instanceof VirtualMachineError) {
				throw e;
			}
			Nachricht.sende(CwKickpunkte.KANAL, "<@" + CwKickpunkte.PING + "> Die automatische Monats-Wins-Auswertung "
					+ monat + " für " + clan + " ist fehlgeschlagen. Bitte per /winsfails prüfen.", CwKickpunkte.PING);
			throw e;
		}
	}

	private static String auswertenText(String clan, YearMonth monat, boolean laufend, boolean scharf, int schwelle,
			String grundName) {
		Clan c = new Clan(clan);
		if (!c.ExistsDB() || c.getPlayersDB().isEmpty()) {
			System.err.println("Monats-Wins: " + clan + " unbekannt oder leer, nichts ausgewertet.");
			return "";
		}
		KickpointReason grund = new KickpointReason(grundName, clan);
		boolean grundDa = grund.Exists();
		Instant monatsBeginn = monat.atDay(1).atStartOfDay(BERLIN).toInstant();
		Instant monatsEnde = monat.plusMonths(1).atDay(1).atStartOfDay(BERLIN).toInstant();
		Instant bis = Instant.now().isBefore(monatsEnde) ? Instant.now() : monatsEnde;

		Map<Urteil, List<String>> gruppen = new HashMap<>();
		List<String> zeilen = new ArrayList<>();
		Map<String, Long> neu = new HashMap<>();
		java.util.Set<String> betroffen = new java.util.HashSet<>();
		// Erst alle urteilen, dann vergeben: Fällt die API zum Termin für viele aus, wird nichts vergeben
		// und der Monat später aus der Datenbank nachgeholt (Review 14.12.).
		record Fall(Player p, String name, Urteil u, Wins w) {
		}
		List<Fall> faelle = new ArrayList<>();
		for (Player p : c.getPlayersDB()) {
			Player.RoleType rolle = p.getRole();
			boolean fuehrung = rolle == Player.RoleType.LEADER || rolle == Player.RoleType.COLEADER
					|| rolle == Player.RoleType.ADMIN || p.isHiddenColeader();
			String name = MessageUtil.unformat(p.getNameDB());
			if (fuehrung) {
				continue;
			}
			boolean abgemeldet = imMonatAbgemeldet(p.getTag(), monat);
			Mitgliedsverlauf.Status dabei = abgemeldet ? Mitgliedsverlauf.Status.JA
					: Mitgliedsverlauf.durchgehend(Mitgliedsverlauf.BOT, Mitgliedsverlauf.FAMILIE, p.getTag(),
							monatsBeginn.plus(NACHFRIST_BEGINN), bis.minus(Duration.ofMinutes(30)), LUECKE, LUECKE_MITTE);
			Wins w = abgemeldet || dabei != Mitgliedsverlauf.Status.JA ? null : rechne(p, monat, laufend);
			faelle.add(new Fall(p, name, urteile(false, abgemeldet, dabei, w, schwelle), w));
		}
		if (laufend && zuVieleOhneDaten(faelle.stream().map(Fall::u).toList())) {
			return null;
		}
		for (Fall f : faelle) {
			Player p = f.p();
			String name = f.name();
			Urteil u = f.u();
			Wins w = f.w();
			if (u == Urteil.KICKPUNKT) {
				StringBuilder z = new StringBuilder("- ").append(name).append(": ").append(w.wins()).append(" Wins");
				if (!grundDa) {
					z.append(" – Grund „").append(grundName).append("“ fehlt in der Datenbank, nichts vergeben");
				} else {
					z.append(" → ").append(grund.getAmount()).append(" KP");
					betroffen.add(p.getTag());
					if (scharf) {
						int id = kpadd.addKPtoDB(p.getTag(), Timestamp.from(Instant.now()), grund,
								Bot.getJda().getSelfUser().getId());
						z.append(" (ID ").append(id).append(")");
					} else {
						neu.merge(p.getTag(), (long) grund.getAmount(), Long::sum);
					}
				}
				zeilen.add(z.toString());
			} else if (u == Urteil.WARNUNG) {
				gruppen.computeIfAbsent(u, k -> new ArrayList<>())
						.add(w.wins() == null ? name + " (keine Daten ab Monatsanfang)" : name + " (" + w.wins() + ")");
			} else if (u != Urteil.GENUG) {
				gruppen.computeIfAbsent(u, k -> new ArrayList<>()).add(name);
			}
		}

		String monatName = Month.of(monat.getMonthValue()).getDisplayName(TextStyle.FULL, Locale.GERMAN) + " "
				+ monat.getYear();
		StringBuilder sb = new StringBuilder();
		if (!scharf) {
			sb.append("<@").append(CwKickpunkte.PING).append("> ");
		}
		sb.append("**Monats-Wins ").append(monatName).append(" – ").append(c.getNameDB()).append("**")
				.append(laufend ? "" : " (nachgeholt)").append("\n");
		sb.append(scharf ? "Vergeben" : "**Probelauf – nichts vergeben.** So wäre es gewesen").append(" (unter ")
				.append(schwelle).append(" Wins, Grund „").append(grundName).append("“):\n");
		if (zeilen.isEmpty()) {
			sb.append("- niemand unter ").append(schwelle).append(" Wins\n");
		}
		for (String z : zeilen) {
			sb.append(z).append("\n");
		}
		haenge(sb, gruppen, Urteil.NICHT_GANZER_MONAT, "Nicht den ganzen Monat in LOST/LOST 2, kein KP");
		haenge(sb, gruppen, Urteil.WARNUNG, "⚠️ Startdaten nicht vom Monatsanfang (wie in /wins), kein KP");
		haenge(sb, gruppen, Urteil.ABGEMELDET, "Im Monat abgemeldet, übersprungen");
		haenge(sb, gruppen, Urteil.MITGLIEDSCHAFT_UNBEKANNT, "Mitgliedschaft nicht feststellbar, kein KP");
		haenge(sb, gruppen, Urteil.KEINE_DATEN, "Wins nicht abrufbar, kein KP");

		List<String> drueber = CwKickpunkte.amMaximum(c, neu);
		long max = c.getMaxKickpoints() == null ? 0 : c.getMaxKickpoints();
		sb.append("\n**Maximum (").append(max).append(" KP) erreicht").append(scharf ? "" : ", wenn vergeben")
				.append(":** ").append(drueber.isEmpty() ? "keiner – niemand muss gekickt werden." : String.join(", ", drueber));

		String text = sb.toString();
		if (scharf) {
			Nachricht.sende(CwKickpunkte.KANAL, text);
			String kick = CwKickpunkte.kickMeldung(c.getNameDB(), CwKickpunkte.amMaximum(c, neu, betroffen), max, true);
			if (kick != null) {
				Nachricht.sende(CwKickpunkte.KANAL, kick, CwKickpunkte.PING);
			}
		} else {
			Nachricht.sende(CwKickpunkte.KANAL, text, CwKickpunkte.PING);
		}
		return text;
	}

	/** Mehr als 20 % ohne abrufbare Wins: API zum Termin vermutlich gestört. */
	static boolean zuVieleOhneDaten(List<Urteil> urteile) {
		if (urteile.isEmpty()) {
			return false;
		}
		long ohne = urteile.stream().filter(u -> u == Urteil.KEINE_DATEN).count();
		return ohne * 5 > urteile.size();
	}

	private static void haenge(StringBuilder sb, Map<Urteil, List<String>> gruppen, Urteil u, String titel) {
		List<String> l = gruppen.get(u);
		if (l != null && !l.isEmpty()) {
			sb.append(titel).append(": ").append(String.join(", ", l)).append("\n");
		}
	}
}
