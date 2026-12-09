package webserver.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.json.JSONObject;
import org.junit.jupiter.api.Test;

class RestApiOderNullTest {

	@Test
	void apiFehlerWirdZuNull() {
		// So scheitert Player.getExpLevelAPI bei Wartung/404 der CR-API.
		assertNull(RestApiServer.oderNull(() -> { throw new datautil.ApiUnavailableException("HTTP 503"); }));
	}

	@Test
	void wertKommtDurch() {
		assertEquals(42, RestApiServer.oderNull(() -> new JSONObject("{\"expLevel\":42}").getInt("expLevel")));
	}
}
