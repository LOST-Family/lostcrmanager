package commands.wins;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

import gnu.trove.map.hash.TLongObjectHashMap;
import net.dv8tion.jda.api.interactions.commands.OptionMapping;
import net.dv8tion.jda.api.utils.data.DataObject;

/**
 * Belegt, warum /cwfails und /winsfails die NumberFormatException fangen müssen:
 * threshold ist als STRING-Option angelegt, JDA parst erst bei getAsInt.
 */
class TextOptionZahlTest {

	private static OptionMapping textOption(String wert) {
		DataObject daten = DataObject.empty().put("type", 3).put("name", "threshold").put("value", wert);
		return new OptionMapping(daten, new TLongObjectHashMap<>(), null, null);
	}

	@Test
	void textOptionMitBuchstabenWirft() {
		assertThrows(NumberFormatException.class, () -> textOption("2k").getAsInt());
	}

	@Test
	void textOptionMitZahlGeht() {
		assertEquals(2000, textOption("2000").getAsInt());
	}
}
