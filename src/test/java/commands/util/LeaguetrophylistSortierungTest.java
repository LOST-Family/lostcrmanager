package commands.util;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import commands.util.leaguetrophylist.Werte;
import datautil.ApiUnavailableException;

class LeaguetrophylistSortierungTest {

	/**
	 * Vorher: der Comparator fragte die API je Vergleich; scheiterte sie für einen
	 * Spieler, flog die ApiUnavailableException aus der Sortierung und die Liste
	 * wurde nicht gespeichert. Jetzt landet er am Ende, die anderen sind sortiert.
	 */
	@Test
	void apiFehlerEinesSpielersKipptDieListeNicht() {
		Map<String, Werte> daten = new HashMap<>();
		daten.put("a", new Werte(5, 0, null, 9000));
		daten.put("b", new Werte(7, 1200, null, 10000));
		daten.put("c", new Werte(7, 1500, null, 10000));
		daten.put("d", new Werte(null, null, 8000, 10000));
		AtomicInteger abrufe = new AtomicInteger();
		ArrayList<String> sortiert = leaguetrophylist.sortiere(List.of("a", "kaputt", "b", "d", "c"), s -> {
			abrufe.incrementAndGet();
			if (s.equals("kaputt"))
				throw new ApiUnavailableException("HTTP 500");
			return daten.get(s);
		}, new HashMap<>());
		assertEquals(List.of("c", "b", "a", "d", "kaputt"), sortiert);
		// je Spieler genau ein Abruf, nicht je Vergleich
		assertEquals(5, abrufe.get());
	}

	@Test
	void nullWerteZaehlenWieOhneApi() {
		Map<String, Werte> werte = new HashMap<>();
		ArrayList<String> sortiert = leaguetrophylist.sortiere(List.of("x", "y"),
				s -> s.equals("x") ? null : new Werte(1, 0, null, 100), werte);
		assertEquals(List.of("y", "x"), sortiert);
		assertEquals(leaguetrophylist.OHNE_API, werte.get("x"));
	}

	@Test
	void zehntausendNimmtStrTrophaeen() {
		assertEquals(8000, new Werte(null, null, 8000, 10000).sortTrophaeen());
		assertEquals(9000, new Werte(null, null, 8000, 9000).sortTrophaeen());
	}
}
