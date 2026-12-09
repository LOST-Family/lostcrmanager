package util;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/**
 * Token-Prüfung der HTTP-Schnittstellen (Link-API, REST-/Verwaltungs-API).
 *
 * Fehlt das Geheimnis in der Umgebung, wird jede Anfrage abgewiesen. Vorher
 * schaltete ein fehlendes LOSTCRMANAGER_API_SECRET bzw. REST_API_TOKEN die
 * Prüfung still ab: jeder Prozess auf dem Server hätte dann Spieler verlinken,
 * Verlinkungen und Clanmitgliedschaften löschen (/api/remove) oder über
 * /api/manage/ im Namen beliebiger Discord-IDs Kickpunkte vergeben können.
 */
public final class ApiToken {

	private ApiToken() {
	}

	/**
	 * @param geheimnis     erwartetes Token aus der Umgebung
	 * @param authorization Kopfzeile Authorization ("Bearer x" oder "x"), darf null sein
	 * @param xApiToken     Kopfzeile X-API-Token, darf null sein (nur ausgewertet, wenn
	 *                      Authorization fehlt)
	 */
	public static boolean erlaubt(String geheimnis, String authorization, String xApiToken) {
		if (geheimnis == null || geheimnis.isEmpty()) {
			return false;
		}
		String angeboten;
		if (authorization != null) {
			angeboten = authorization.startsWith("Bearer ") ? authorization.substring(7) : authorization;
		} else {
			angeboten = xApiToken;
		}
		if (angeboten == null) {
			return false;
		}
		return MessageDigest.isEqual(geheimnis.getBytes(StandardCharsets.UTF_8),
				angeboten.getBytes(StandardCharsets.UTF_8));
	}
}
