package lostcrmanager;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

import datautil.ApiUnavailableException;

class ReminderLevelTest {

	/** Vorher flog die Exception aus sendReminder (nur JSONException gefangen). */
	@Test
	void apiFehlerKostetNurDenPing() {
		assertNull(Bot.levelOderNull(() -> {
			throw new ApiUnavailableException("Spieler-Daten fuer #X: HTTP 500");
		}, "#X"));
	}

	@Test
	void levelKommtDurch() {
		assertEquals(52, Bot.levelOderNull(() -> 52, "#X"));
	}
}
