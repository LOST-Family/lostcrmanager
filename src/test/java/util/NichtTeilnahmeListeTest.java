package util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.json.JSONObject;
import org.junit.jupiter.api.Test;

class NichtTeilnahmeListeTest {

	@Test
	void nurZweimalNullDecksUndNochImClan() {
		Map<String, Integer> letztes = Map.of("#A", 0, "#B", 0, "#C", 4, "#D", 0, "#E", 0);
		Map<String, Integer> davor = Map.of("#A", 0, "#B", 2, "#C", 0, "#E", 0);
		// #A: zweimal 0 → ja; #B: davor gespielt; #C: zuletzt gespielt; #D: davor nicht im Clan; #E: nicht mehr im Clan
		assertEquals(List.of("#A"), NichtTeilnahmeListe.zweimalNicht(letztes, davor, Set.of("#A", "#B", "#C", "#D")));
	}

	@Test
	void teilnehmerNurVomEigenenClan() {
		JSONObject r = new JSONObject("{\"standings\":[{\"clan\":{\"tag\":\"#X\",\"participants\":[{\"tag\":\"#Q\",\"decksUsed\":0}]}},"
				+ "{\"clan\":{\"tag\":\"" + NichtTeilnahmeListe.CLAN + "\",\"participants\":[{\"tag\":\"#A\",\"decksUsed\":3},{\"tag\":\"#B\"}]}}]}");
		assertEquals(Map.of("#A", 3, "#B", 0), NichtTeilnahmeListe.teilnehmer(r));
	}

	@Test
	void textPingtKim() {
		String t = NichtTeilnahmeListe.text(List.of("Anna (#A)"), List.of("Cora (#C)"), List.of("Bert (#B)"),
				LocalDate.of(2026, 12, 14));
		assertTrue(t.startsWith("<@" + NichtTeilnahmeListe.PING + ">"));
		assertTrue(t.indexOf("- Anna (#A)") < t.indexOf("Liste 2"));
		assertTrue(t.indexOf("- Cora (#C)") > t.indexOf("Liste 2"));
		assertTrue(t.contains("14.12.2026"));
		assertTrue(t.contains("Abgemeldet, nicht aufgeführt: Bert (#B)"));
	}
}
