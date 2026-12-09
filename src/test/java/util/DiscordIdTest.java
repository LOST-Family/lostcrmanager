package util;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class DiscordIdTest {

	@Test
	void snowflakeGilt() {
		assertTrue(DiscordId.istGueltig("733857906117574717"));
	}

	/** Das hätte /link vorher als discord_id gespeichert. */
	@Test
	void erwaehnungNameUndLeerGeltenNicht() {
		assertFalse(DiscordId.istGueltig("<@733857906117574717>"));
		assertFalse(DiscordId.istGueltig("Pixel"));
		assertFalse(DiscordId.istGueltig(""));
		assertFalse(DiscordId.istGueltig(null));
		assertFalse(DiscordId.istGueltig("123"));
	}
}
