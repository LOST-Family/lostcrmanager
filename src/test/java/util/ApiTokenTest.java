package util;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class ApiTokenTest {

	@Test
	void ohneGeheimnisWirdAbgewiesen() {
		// Vorher: fehlende Umgebungsvariable = Prüfung aus, alles erlaubt.
		assertFalse(ApiToken.erlaubt(null, null, null));
		assertFalse(ApiToken.erlaubt("", "Bearer ", null));
		assertFalse(ApiToken.erlaubt(null, "Bearer irgendwas", null));
	}

	@Test
	void richtigesTokenGeht() {
		assertTrue(ApiToken.erlaubt("geheim", "Bearer geheim", null));
		assertTrue(ApiToken.erlaubt("geheim", "geheim", null));
		assertTrue(ApiToken.erlaubt("geheim", null, "geheim"));
	}

	@Test
	void falschesOderFehlendesTokenGehtNicht() {
		assertFalse(ApiToken.erlaubt("geheim", "Bearer geheim2", null));
		assertFalse(ApiToken.erlaubt("geheim", null, null));
		assertFalse(ApiToken.erlaubt("geheim", "Bearer falsch", "geheim"));
	}
}
