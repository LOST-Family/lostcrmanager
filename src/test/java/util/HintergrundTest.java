package util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.json.JSONObject;
import org.junit.jupiter.api.Test;

class HintergrundTest {

	@Test
	void fehlendesApiFeldDannBekommtNutzerTrotzdemEineAntwort() {
		List<String> gemeldet = new ArrayList<>();
		// So bricht z. B. /playerinfo ab, wenn der API-Antwort ein Feld fehlt (getJSONObject).
		Hintergrund.fuehreAus(() -> new JSONObject("{}").getJSONObject("clan"), gemeldet::add);
		assertEquals(List.of(Hintergrund.FEHLERTEXT), gemeldet);
	}

	@Test
	void auchErrorWirdGemeldet() {
		List<String> gemeldet = new ArrayList<>();
		Hintergrund.fuehreAus(() -> {
			throw new NoClassDefFoundError("x");
		}, gemeldet::add);
		assertEquals(1, gemeldet.size());
	}

	@Test
	void vmFehlerWirdNachDerMeldungWeitergeworfen() {
		List<String> gemeldet = new ArrayList<>();
		assertThrows(StackOverflowError.class, () -> Hintergrund.fuehreAus(() -> {
			throw new StackOverflowError();
		}, gemeldet::add));
		assertEquals(1, gemeldet.size());
	}

	@Test
	void erfolgMeldetNichts() {
		List<String> gemeldet = new ArrayList<>();
		boolean[] lief = { false };
		Hintergrund.fuehreAus(() -> lief[0] = true, gemeldet::add);
		assertTrue(lief[0]);
		assertTrue(gemeldet.isEmpty());
	}

	@Test
	void scheiterndeMeldungWirftNicht() {
		Hintergrund.fuehreAus(() -> {
			throw new IllegalStateException();
		}, t -> {
			throw new RuntimeException("Discord weg");
		});
	}
}
