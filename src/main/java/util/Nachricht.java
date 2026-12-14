package util;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import org.json.JSONArray;
import org.json.JSONObject;

import lostcrmanager.Bot;
import net.dv8tion.jda.api.entities.channel.middleman.MessageChannel;
import net.dv8tion.jda.api.utils.FileUpload;

/**
 * Nachrichten der Automatiken (CW-Kickpunkte, Monats-Wins, Season-Umsortierung) mit eng gesetzten
 * Pings: gepingt wird nur, wer ausdrücklich übergeben wird – Rollen, @everyone und alle anderen
 * Nutzer-Erwähnungen im Text bleiben stumm (Spielernamen sind fremder Text).
 *
 * Lange Texte werden an Zeilengrenzen in Stücke unter 1900 Zeichen geteilt; jedes Stück, das eine der
 * erlaubten Erwähnungen enthält, pingt genau die.
 *
 * Kanäle, die JDA nicht im Cache hat (archivierte private Threads wie „Lost 1“/„Lost 2“), gehen
 * über die REST-Schnittstelle von Discord.
 */
public final class Nachricht {

	public static final int STUECK = 1900;

	/** Austauschbar für Tests. */
	public interface Ausgang {
		void text(String kanal, String text, Set<String> pings);

		void datei(String kanal, String text, String dateiname, String inhalt, Set<String> pings);

		/** Text + Datei + ein (roter) Knopf; knopfId null = ohne Knopf. */
		void mitKnopf(String kanal, String text, String dateiname, String inhalt, Set<String> pings, String knopfId,
				String knopfText);
	}

	static volatile Ausgang ausgang = new Discord();

	private Nachricht() {
	}

	public static void setzeAusgang(Ausgang a) {
		ausgang = a;
	}

	public static Ausgang ausgang() {
		return ausgang;
	}

	/** Sendet text in den Kanal; nur die übergebenen Nutzer-IDs werden gepingt. */
	public static void sende(String kanal, String text, String... pings) {
		sende(kanal, text, List.of(pings));
	}

	public static void sende(String kanal, String text, Collection<String> pings) {
		Set<String> erlaubt = new LinkedHashSet<>(pings);
		for (String teil : teile(text)) {
			Set<String> hier = new LinkedHashSet<>();
			for (String id : erlaubt) {
				if (teil.contains("<@" + id + ">")) {
					hier.add(id);
				}
			}
			ausgang.text(kanal, teil, hier);
		}
	}

	/** Kurzer Text plus Datei (vollständige Liste); text wird auf ein Stück gekürzt. */
	public static void sendeMitDatei(String kanal, String text, String dateiname, String inhalt, String... pings) {
		String kurz = text.length() > STUECK ? text.substring(0, STUECK - 20) + "\n… (alles in der Datei)" : text;
		Set<String> hier = new LinkedHashSet<>();
		for (String id : pings) {
			if (kurz.contains("<@" + id + ">")) {
				hier.add(id);
			}
		}
		ausgang.datei(kanal, kurz, dateiname, inhalt, hier);
	}

	public static void sendeMitKnopf(String kanal, String text, String dateiname, String inhalt, String knopfId,
			String knopfText, String... pings) {
		String kurz = text.length() > STUECK ? text.substring(0, STUECK - 20) + "\n… (alles in der Datei)" : text;
		Set<String> hier = new LinkedHashSet<>();
		for (String id : pings) {
			if (kurz.contains("<@" + id + ">")) {
				hier.add(id);
			}
		}
		ausgang.mitKnopf(kanal, kurz, dateiname, inhalt, hier, knopfId, knopfText);
	}

	static List<String> teile(String text) {
		List<String> teile = new ArrayList<>();
		StringBuilder teil = new StringBuilder();
		for (String zeile : text.split("\n", -1)) {
			while (zeile.length() > STUECK) { // eine einzelne überlange Zeile hart teilen
				if (teil.length() > 0) {
					teile.add(teil.toString());
					teil.setLength(0);
				}
				teile.add(zeile.substring(0, STUECK));
				zeile = zeile.substring(STUECK);
			}
			if (teil.length() > 0 && teil.length() + zeile.length() + 1 > STUECK) {
				teile.add(teil.toString());
				teil.setLength(0);
			}
			teil.append(zeile).append("\n");
		}
		if (!teil.toString().isBlank()) {
			teile.add(teil.toString());
		}
		return teile;
	}

	static JSONObject erwaehnungen(Set<String> pings) {
		return new JSONObject().put("parse", new JSONArray()).put("users", new JSONArray(pings));
	}

	/** Der echte Weg: JDA, wenn der Kanal im Cache liegt, sonst REST. */
	static final class Discord implements Ausgang {

		private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

		@Override
		public void text(String kanal, String text, Set<String> pings) {
			MessageChannel k = Bot.getJda() == null ? null : Bot.getJda().getChannelById(MessageChannel.class, kanal);
			if (k != null) {
				k.sendMessage(text).setAllowedMentions(Collections.emptyList())
						.mentionUsers(pings.toArray(new String[0])).queue(null,
								f -> System.err.println("Nachricht an " + kanal + " gescheitert: " + f.getMessage()));
				return;
			}
			rest(kanal, new JSONObject().put("content", text).put("allowed_mentions", erwaehnungen(pings)));
		}

		@Override
		public void datei(String kanal, String text, String dateiname, String inhalt, Set<String> pings) {
			MessageChannel k = Bot.getJda() == null ? null : Bot.getJda().getChannelById(MessageChannel.class, kanal);
			if (k == null) {
				System.err.println("Nachricht: Kanal " + kanal + " für Datei nicht gefunden, schicke nur den Text.");
				text(kanal, text, pings);
				return;
			}
			k.sendMessage(text).addFiles(FileUpload.fromData(inhalt.getBytes(StandardCharsets.UTF_8), dateiname))
					.setAllowedMentions(Collections.emptyList()).mentionUsers(pings.toArray(new String[0]))
					.queue(null, f -> System.err.println("Datei an " + kanal + " gescheitert: " + f.getMessage()));
		}

		@Override
		public void mitKnopf(String kanal, String text, String dateiname, String inhalt, Set<String> pings,
				String knopfId, String knopfText) {
			MessageChannel k = Bot.getJda() == null ? null : Bot.getJda().getChannelById(MessageChannel.class, kanal);
			if (k == null) {
				System.err.println("Nachricht: Kanal " + kanal + " für Knopf nicht gefunden, schicke nur den Text.");
				text(kanal, text, pings);
				return;
			}
			var aktion = k.sendMessage(text)
					.addFiles(FileUpload.fromData(inhalt.getBytes(StandardCharsets.UTF_8), dateiname))
					.setAllowedMentions(Collections.emptyList()).mentionUsers(pings.toArray(new String[0]));
			if (knopfId != null) {
				aktion = aktion.addActionRow(
						net.dv8tion.jda.api.interactions.components.buttons.Button.danger(knopfId, knopfText));
			}
			aktion.queue(null, f -> System.err.println("Nachricht mit Knopf an " + kanal + " gescheitert: " + f.getMessage()));
		}

		private static void rest(String kanal, JSONObject body) {
			String token = System.getenv("CR_MANAGER_TOKEN");
			if (token == null || token.isBlank()) {
				System.err.println("Nachricht: kein Token, " + kanal + " nicht erreichbar.");
				return;
			}
			for (int versuch = 1; versuch <= 3; versuch++) {
				try {
					HttpRequest req = HttpRequest.newBuilder(URI.create("https://discord.com/api/v10/channels/" + kanal + "/messages"))
							.timeout(Duration.ofSeconds(20)).header("Authorization", "Bot " + token)
							.header("Content-Type", "application/json").header("User-Agent", "DiscordBot (lostcrmanager, 1)")
							.POST(HttpRequest.BodyPublishers.ofString(body.toString(), StandardCharsets.UTF_8)).build();
					HttpResponse<String> r = HTTP.send(req, HttpResponse.BodyHandlers.ofString());
					if (r.statusCode() / 100 == 2) {
						return;
					}
					if (r.statusCode() == 429) {
						double warte = new JSONObject(r.body()).optDouble("retry_after", 2.0);
						Thread.sleep((long) (Math.min(warte, 30) * 1000) + 250);
						continue;
					}
					// Kein Text der Antwort ins Log: der könnte die Nachricht spiegeln.
					System.err.println("Nachricht an " + kanal + " gescheitert: HTTP " + r.statusCode());
					return;
				} catch (InterruptedException e) {
					Thread.currentThread().interrupt();
					return;
				} catch (Exception e) {
					// Nicht wiederholen: ein Abbruch nach dem Senden hieße die Nachricht doppelt.
					System.err.println("Nachricht an " + kanal + " gescheitert: " + e.getMessage());
					return;
				}
			}
		}
	}
}
