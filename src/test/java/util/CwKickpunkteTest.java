package util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.json.JSONObject;
import org.junit.jupiter.api.Test;

class CwKickpunkteTest {

	private static final String C = "#G02QU2LL";

	private static String log(int index, int ende) {
		return "{\"periodIndex\":" + index + ",\"items\":[{\"clan\":{\"tag\":\"" + C + "\"},\"progressEndOfDay\":" + ende
				+ "},{\"clan\":{\"tag\":\"#ANDERS\"},\"progressEndOfDay\":10000}]}";
	}

	private static JSONObject rennen(String typ, String... logs) {
		return new JSONObject("{\"periodType\":\"" + typ + "\",\"periodLogs\":[" + String.join(",", logs) + "]}");
	}

	@Test
	void tag3NochNichtFertig() {
		assertNull(CwKickpunkte.zielNachTag3(rennen("warDay", log(3, 3323), log(4, 6515)), C));
	}

	@Test
	void zielNachTag3Erreicht() {
		assertEquals(Boolean.TRUE, CwKickpunkte.zielNachTag3(rennen("warDay", log(3, 3323), log(4, 6515), log(5, 10000)), C));
	}

	@Test
	void zielNachTag3NichtErreicht() {
		assertEquals(Boolean.FALSE, CwKickpunkte.zielNachTag3(rennen("warDay", log(3, 2000), log(4, 5000), log(5, 8000)), C));
	}

	@Test
	void spaetereSektionZaehltAuchModulo7() {
		assertEquals(Boolean.TRUE, CwKickpunkte.zielNachTag3(rennen("warDay", log(10, 4000), log(11, 8000), log(12, 10050)), C));
	}

	@Test
	void trainingstageIgnorierenAlteLogs() {
		assertNull(CwKickpunkte.zielNachTag3(rennen("training", log(3, 4000), log(4, 8000), log(5, 10050)), C));
	}

	@Test
	void kolosseumImmerVierTage() {
		assertEquals(Boolean.FALSE, CwKickpunkte.zielNachTag3(rennen("colosseum", log(3, 40000), log(4, 80000), log(5, 120000)), C));
	}

	@Test
	void gruende() {
		assertEquals(CwKickpunkte.GRUND_NICHT, CwKickpunkte.grundFuer(null, true));
		assertEquals(CwKickpunkte.GRUND_NICHT, CwKickpunkte.grundFuer(new int[] { 0, 0 }, false));
		assertEquals(CwKickpunkte.GRUND_NICHT, CwKickpunkte.grundFuer(new int[] { 0, 0 }, null));
		assertEquals(CwKickpunkte.GRUND_3, CwKickpunkte.grundFuer(new int[] { 1099, 8 }, true));
		assertNull(CwKickpunkte.grundFuer(new int[] { 1100, 8 }, true));
		assertEquals(CwKickpunkte.GRUND_4, CwKickpunkte.grundFuer(new int[] { 1499, 12 }, false));
		assertNull(CwKickpunkte.grundFuer(new int[] { 1500, 16 }, false));
		assertNull(CwKickpunkte.grundFuer(new int[] { 200, 4 }, null));
	}
}
