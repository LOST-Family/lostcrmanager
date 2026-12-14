package util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.time.Instant;

import org.junit.jupiter.api.Test;

class InaktivitaetTest {

	private static final Instant JETZT = Instant.parse("2026-12-14T20:00:00Z");

	@Test
	void zeitAusApi() {
		assertEquals(Instant.parse("2026-12-14T19:59:00Z"), Inaktivitaet.zeit("20261214T195900.000Z"));
		assertNull(Inaktivitaet.zeit(null));
		assertNull(Inaktivitaet.zeit("kaputt"));
	}

	@Test
	void sechsTageReichenNicht() {
		assertFalse(Inaktivitaet.faellig(JETZT.minus(Duration.ofDays(6)).minusSeconds(3600 * 23), null, JETZT, 7));
	}

	@Test
	void abSiebenTagenFaellig() {
		assertTrue(Inaktivitaet.faellig(JETZT.minus(Duration.ofDays(7)), null, JETZT, 7));
		assertTrue(Inaktivitaet.faellig(JETZT.minus(Duration.ofDays(34)), null, JETZT, 7));
	}

	@Test
	void nachAbmeldungZaehltErstAbEnde() {
		Instant last = JETZT.minus(Duration.ofDays(20));
		assertFalse(Inaktivitaet.faellig(last, JETZT.minus(Duration.ofDays(2)), JETZT, 7));
		assertTrue(Inaktivitaet.faellig(last, JETZT.minus(Duration.ofDays(8)), JETZT, 7));
	}

	@Test
	void alteAbmeldungVorLastSeenZaehltNicht() {
		Instant last = JETZT.minus(Duration.ofDays(8));
		assertTrue(Inaktivitaet.faellig(last, JETZT.minus(Duration.ofDays(30)), JETZT, 7));
	}

	@Test
	void ohneLastSeenNie() {
		assertFalse(Inaktivitaet.faellig(null, null, JETZT, 7));
	}
}
