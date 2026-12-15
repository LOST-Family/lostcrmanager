package datautil;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import testhilfe.CrApiAttrappe;

/**
 * Ein Spieler, den die API nicht kennt (404), wird eine halbe Stunde nicht erneut abgefragt
 * (Anlass 15.12.2026: geloeschtes Konto, ~600 Fehlabrufe am Tag ueber /api/coleaders).
 */
class SpielerFehltTest {

	private static final String TAG = "#FEHLT1";
	private static final String PFAD = "/players/" + TAG;

	private CrApiAttrappe api;
	private final AtomicLong uhr = new AtomicLong(1_000_000L);

	@BeforeEach
	void auf() throws Exception {
		api = new CrApiAttrappe();
		APIUtil.fehltUhr = uhr::get;
	}

	@AfterEach
	void zu() {
		APIUtil.fehltUhr = System::currentTimeMillis;
		APIUtil.fehltVergessen();
		api.close();
	}

	@Test
	void vierNullVierWirdGemerktUndLaeuftAb() {
		assertNull(APIUtil.getPlayerJson(TAG));
		assertNull(APIUtil.getPlayerJson(TAG));
		assertThrows(ApiUnavailableException.class, () -> APIUtil.getPlayerJsonObject(TAG));
		assertEquals(1, api.anzahl(PFAD), "nur der erste Aufruf geht an die API");

		// Selbst wenn es den Spieler inzwischen gaebe: innerhalb der Frist kein Abruf
		api.setze(PFAD, 200, CrApiAttrappe.spielerJson(TAG, "Wieder da", 40, 10));
		uhr.addAndGet(APIUtil.FEHLT_MERKEN_MS - 1);
		assertNull(APIUtil.getPlayerJson(TAG));
		assertEquals(1, api.anzahl(PFAD));

		uhr.addAndGet(1);
		assertNotNull(APIUtil.getPlayerJson(TAG));
		assertEquals(2, api.anzahl(PFAD));
		// Erfolg wird nicht gemerkt: jeder weitere Aufruf fragt wieder
		assertNotNull(APIUtil.getPlayerJson(TAG));
		assertEquals(3, api.anzahl(PFAD));
	}

	@Test
	void andereFehlerWerdenNichtGemerkt() {
		api.setze(PFAD, 503, "{\"reason\":\"inMaintenance\"}");
		assertNull(APIUtil.getPlayerJson(TAG));
		assertNull(APIUtil.getPlayerJson(TAG));
		assertEquals(2, api.anzahl(PFAD), "Wartung/5xx fragt jedes Mal neu");
		api.setze(PFAD, 200, CrApiAttrappe.spielerJson(TAG, "Da", 40, 10));
		assertNotNull(APIUtil.getPlayerJson(TAG));
	}

	@Test
	void andererSpielerBleibtUnberuehrt() {
		assertNull(APIUtil.getPlayerJson(TAG));
		api.setze("/players/#DA1", 200, CrApiAttrappe.spielerJson("#DA1", "Da", 40, 10));
		assertNotNull(APIUtil.getPlayerJson("#DA1"));
		assertNotNull(APIUtil.getPlayerJson("#DA1"));
		assertEquals(2, api.anzahl("/players/#DA1"));
	}
}
