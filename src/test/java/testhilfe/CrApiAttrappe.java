package testhilfe;

import java.io.IOException;
import java.io.OutputStream;
import java.lang.reflect.Field;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

import com.sun.net.httpserver.HttpServer;

import datautil.APIUtil;

/**
 * Lokale Attrappe der Clash-Royale-API auf einem freien Port (Port 0).
 *
 * Wird über den API-Umschalter eingehängt (API_UMSCHALTER zeigt in den Tests
 * per pom auf target/test-api-umschalter.conf): die Datei bekommt die Adresse
 * der Attrappe und einen Test-Key. Antworten werden je Pfad (ohne /v1,
 * dekodiert, z. B. „/players/#ABC“) vorgegeben; Unbekanntes gibt 404.
 */
public final class CrApiAttrappe implements AutoCloseable {

	public record Antwort(int status, String body, long verzoegerungMs) {
	}

	/** Mitgeschnittene Anfrage. */
	public record Anfrage(String methode, String pfad, String rohPfad, String query, String auth, String body) {
	}

	public static final String TEST_KEY = "test-cr-key";

	private final HttpServer server;
	private final Map<String, Antwort> antworten = new ConcurrentHashMap<>();
	public final List<Anfrage> anfragen = new CopyOnWriteArrayList<>();

	public CrApiAttrappe() throws IOException {
		server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
		server.createContext("/", ex -> {
			String pfad = ex.getRequestURI().getPath().replaceFirst("^/v1", "");
			String body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
			anfragen.add(new Anfrage(ex.getRequestMethod(), pfad, ex.getRequestURI().getRawPath(),
					ex.getRequestURI().getRawQuery(), ex.getRequestHeaders().getFirst("Authorization"), body));
			Antwort a = antworten.getOrDefault(pfad,
					new Antwort(404, "{\"reason\":\"notFound\"}", 0));
			if (a.verzoegerungMs() > 0) {
				try {
					Thread.sleep(a.verzoegerungMs());
				} catch (InterruptedException e) {
					Thread.currentThread().interrupt();
				}
			}
			byte[] b = a.body().getBytes(StandardCharsets.UTF_8);
			ex.getResponseHeaders().set("Content-Type", "application/json");
			try {
				ex.sendResponseHeaders(a.status(), b.length == 0 ? -1 : b.length);
				if (b.length > 0) {
					try (OutputStream os = ex.getResponseBody()) {
						os.write(b);
					}
				}
			} catch (IOException e) {
				// Client hat schon aufgegeben (Zeitlimit-Test)
			} finally {
				ex.close();
			}
		});
		server.start();
		APIUtil.fehltVergessen();
		einhaengen("http://127.0.0.1:" + port() + "/v1", TEST_KEY);
	}

	public int port() {
		return server.getAddress().getPort();
	}

	public CrApiAttrappe setze(String pfad, int status, String body) {
		antworten.put(pfad, new Antwort(status, body, 0));
		return this;
	}

	public CrApiAttrappe setzeLangsam(String pfad, int status, String body, long ms) {
		antworten.put(pfad, new Antwort(status, body, ms));
		return this;
	}

	public long anzahl(String pfad) {
		return anfragen.stream().filter(a -> a.pfad().equals(pfad)).count();
	}

	@Override
	public void close() {
		server.stop(0);
		// Umschalter zurück auf „nirgendwohin“, damit kein späterer Test zufällig hierher fragt
		einhaengen("http://crapi.invalid/v1", TEST_KEY);
	}

	/** Schreibt die Umschalter-Datei und zwingt APIUtil, sie sofort neu zu lesen. */
	public static void einhaengen(String url, String key) {
		String datei = System.getenv("API_UMSCHALTER");
		if (datei == null) {
			throw new IllegalStateException("API_UMSCHALTER nicht gesetzt – Tests über Maven starten");
		}
		try {
			Files.writeString(Path.of(datei), "url=" + url + "\nkey=" + key + "\n");
			setzeStatisch("umschalterStand", Long.MIN_VALUE);
			setzeStatisch("umschalterGeprueft", 0L);
		} catch (IOException | ReflectiveOperationException e) {
			throw new IllegalStateException(e);
		}
	}

	private static void setzeStatisch(String feld, long wert) throws ReflectiveOperationException {
		Field f = APIUtil.class.getDeclaredField(feld);
		f.setAccessible(true);
		f.setLong(null, wert);
	}

	// ---- typische Antworten ----

	public static String spielerJson(String tag, String name, int expLevel, int wins) {
		return "{\"tag\":\"" + tag + "\",\"name\":\"" + name + "\",\"expLevel\":" + expLevel + ",\"wins\":" + wins
				+ ",\"trophies\":9000}";
	}
}
