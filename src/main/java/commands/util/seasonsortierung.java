package commands.util;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import javax.annotation.Nonnull;

import datawrapper.Player;
import datawrapper.User;
import net.dv8tion.jda.api.events.interaction.command.CommandAutoCompleteInteractionEvent;
import net.dv8tion.jda.api.events.interaction.command.SlashCommandInteractionEvent;
import net.dv8tion.jda.api.events.interaction.component.ButtonInteractionEvent;
import net.dv8tion.jda.api.hooks.ListenerAdapter;
import net.dv8tion.jda.api.interactions.commands.Command;
import net.dv8tion.jda.api.interactions.commands.OptionMapping;
import net.dv8tion.jda.api.interactions.components.buttons.Button;
import net.dv8tion.jda.api.utils.FileUpload;
import util.Einstellungen;
import util.Hintergrund;
import util.ListenDatei;
import util.SeasonUmsortierung;

/**
 * /seasonsortierung [liste]: Vorschau der Season-Umsortierung (util.SeasonUmsortierung) für eine
 * League-Trophy-Liste, ohne etwas zu ändern. Dazu die Knöpfe unter der Vorschau, die der Bot zum
 * Season-Reset postet: „Ausführen“ → Rückfrage → ausführen. Drücken dürfen nur Anführer und Admins von
 * LOST oder LOST 2, und nur innerhalb von 72 Stunden nach der Liste.
 */
public class seasonsortierung extends ListenerAdapter {

	static final String KNOPF = SeasonUmsortierung.KNOPF_ID;
	static final String BESTAETIGEN = "season_bestaetigen_";

	@Override
	public void onSlashCommandInteraction(@Nonnull SlashCommandInteractionEvent event) {
		if (!event.getName().equals("seasonsortierung")) {
			return;
		}
		if (!new User(event.getUser().getId()).isColeaderOrHigher()) {
			event.reply("Du musst mindestens Vize-Anführer eines Clans sein.").setEphemeral(true).queue();
			return;
		}
		OptionMapping opt = event.getOption("liste");
		Long ms;
		if (opt == null) {
			ms = SeasonUmsortierung.neuesteListe();
		} else {
			try {
				ms = Long.parseLong(opt.getAsString().trim());
			} catch (NumberFormatException e) {
				event.reply("Bitte eine Liste aus der Auswahl nehmen.").setEphemeral(true).queue();
				return;
			}
		}
		if (ms == null) {
			event.reply("Es gibt noch keine League-Trophy-Liste.").setEphemeral(true).queue();
			return;
		}
		final long liste = ms;
		event.deferReply().queue();
		Hintergrund.starte(event.getHook(), "seasonsortierung", () -> {
			try {
				String[] v = SeasonUmsortierung.vorschau(liste);
				event.getHook().editOriginal(kuerze(v[0])).setAllowedMentions(Collections.emptyList())
						.setFiles(FileUpload.fromData(v[1].getBytes(StandardCharsets.UTF_8), "Season-Vorschau.txt"))
						.queue();
			} catch (Exception e) {
				event.getHook().editOriginal("Vorschau gescheitert: " + e.getMessage()).queue();
			}
		});
	}

	@Override
	public void onCommandAutoCompleteInteraction(@Nonnull CommandAutoCompleteInteractionEvent event) {
		if (!event.getName().equals("seasonsortierung") || !event.getFocusedOption().getName().equals("liste")) {
			return;
		}
		String eingabe = event.getFocusedOption().getValue().toLowerCase();
		File ordner = new File(leaguetrophylist.getRunningJarDirectory(), "CRManager_ListFiles");
		List<Command.Choice> wahl = new ArrayList<>();
		for (Map.Entry<Long, File> e : ListenDatei.alle(ordner).descendingMap().entrySet()) {
			String text = "Liste vom " + SeasonUmsortierung.zeit(e.getKey());
			if (text.toLowerCase().contains(eingabe) || Long.toString(e.getKey()).contains(eingabe)) {
				wahl.add(new Command.Choice(text, Long.toString(e.getKey())));
			}
			if (wahl.size() >= 25) {
				break;
			}
		}
		event.replyChoices(wahl).queue();
	}

	@Override
	public void onButtonInteraction(@Nonnull ButtonInteractionEvent event) {
		String id = event.getComponentId();
		if (!id.startsWith(KNOPF) && !id.startsWith(BESTAETIGEN)) {
			return;
		}
		long ms;
		try {
			ms = Long.parseLong(id.substring(id.lastIndexOf('_') + 1));
		} catch (NumberFormatException e) {
			event.reply("Unbekannter Knopf.").setEphemeral(true).queue();
			return;
		}
		String nein = darf(event.getUser().getId(), ms, System.currentTimeMillis());
		if (nein != null) {
			event.reply(nein).setEphemeral(true).queue();
			return;
		}
		if (id.startsWith(KNOPF)) {
			event.reply("Wirklich ausführen? Danach werden Spieler im Bot verschoben, Rollen getauscht und die "
					+ "Pinglisten in Lost 1 / Lost 2 gepostet.").setEphemeral(true)
					.addActionRow(Button.danger(BESTAETIGEN + ms, "Ja, ausführen")).queue();
			return;
		}
		event.deferReply(true).queue();
		Hintergrund.starte(event.getHook(), "season-ausfuehren", () -> {
			String bericht = SeasonUmsortierung.ausfuehren(ms, "ausgelöst von " + event.getUser().getName());
			event.getHook().editOriginal(kuerze(bericht)).setAllowedMentions(Collections.emptyList()).queue();
		});
	}

	/** null = darf; sonst der Grund. */
	static String darf(String discordId, long listeMs, long jetzt) {
		User u = new User(discordId);
		Player.RoleType a = u.getClanRoles().get(SeasonUmsortierung.LOST);
		Player.RoleType b = u.getClanRoles().get(SeasonUmsortierung.LOST2);
		boolean ok = a == Player.RoleType.ADMIN || a == Player.RoleType.LEADER || b == Player.RoleType.ADMIN
				|| b == Player.RoleType.LEADER;
		if (!ok) {
			return "Ausführen dürfen nur Anführer und Admins von LOST oder LOST 2.";
		}
		if (!Einstellungen.an(SeasonUmsortierung.BEREICH, "knopf", false)) {
			return "Ausführen per Knopf ist noch ausgeschaltet (erst nach Lennis Okay) – bitte von Hand sortieren.";
		}
		return SeasonUmsortierungRegeln.knopfNochGueltig(listeMs, jetzt,
				Einstellungen.text(SeasonUmsortierung.BEREICH, "ausgefuehrt_liste", null),
				Einstellungen.text(SeasonUmsortierung.BEREICH, "modus", "vorschau"));
	}

	static String kuerze(String t) {
		return t.length() > 1900 ? t.substring(0, 1880) + "\n… (Rest in der Datei)" : t;
	}

	/** Regeln des Knopfs, ohne Discord. */
	static final class SeasonUmsortierungRegeln {
		static String knopfNochGueltig(long listeMs, long jetzt, String ausgefuehrt, String modus) {
			if ("aus".equalsIgnoreCase(modus)) {
				return "Die Season-Umsortierung ist ausgeschaltet.";
			}
			if (SeasonUmsortierung.schonAusgefuehrt(listeMs, ausgefuehrt)) {
				return "Diese Liste wurde schon ausgeführt.";
			}
			if (jetzt - listeMs > 72L * 3600 * 1000) {
				return "Die Liste ist älter als 72 Stunden – zu alt zum Ausführen (" + Instant.ofEpochMilli(listeMs) + ").";
			}
			return null;
		}
	}
}
