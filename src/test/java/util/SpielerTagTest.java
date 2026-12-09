package util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

class SpielerTagTest {

	@Test
	void kleinesOWirdZuNull() {
		assertEquals("#2PY08", SpielerTag.normalisiere("#2pyo8"));
		assertEquals("#2PY08", SpielerTag.normalisiere("2pyo8"));
	}

	@Test
	void grossesOWirdZuNull() {
		assertEquals("#2PY08", SpielerTag.normalisiere("#2PYO8"));
	}

	@Test
	void leerraumUndRaute() {
		assertEquals("#ABC", SpielerTag.normalisiere("  abc "));
		assertEquals("#ABC", SpielerTag.normalisiere(" #abc"));
	}

	@Test
	void nullBleibtNull() {
		assertNull(SpielerTag.normalisiere(null));
	}

	/** Der alte Ausdruck der Link-API (LinkWebServer, bis 09.12.2026) – belegt den Fehler. */
	@Test
	void alteReihenfolgeWarFalsch() {
		String alt = "#2pyo8".replaceAll("O", "0").toUpperCase();
		assertNotEquals(SpielerTag.normalisiere("#2pyo8"), alt);
		assertEquals("#2PYO8", alt);
	}
}
