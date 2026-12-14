package testhilfe;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

/** Kleiner HTTP-Client für die Tests der eigenen Schnittstellen. */
public final class Http {

	private static final HttpClient CLIENT = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

	public record Antwort(int status, String body) {
		public org.json.JSONObject json() {
			return new org.json.JSONObject(body);
		}
	}

	private Http() {
	}

	public static Antwort anfrage(String methode, String url, String body, String... kopfzeilen) {
		try {
			HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(30));
			for (int i = 0; i + 1 < kopfzeilen.length; i += 2) {
				b.header(kopfzeilen[i], kopfzeilen[i + 1]);
			}
			b.method(methode, body == null ? HttpRequest.BodyPublishers.noBody()
					: HttpRequest.BodyPublishers.ofString(body));
			HttpResponse<String> r = CLIENT.send(b.build(), HttpResponse.BodyHandlers.ofString());
			return new Antwort(r.statusCode(), r.body());
		} catch (Exception e) {
			throw new IllegalStateException(e);
		}
	}
}
