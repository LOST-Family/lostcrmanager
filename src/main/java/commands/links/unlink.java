package commands.links;

import java.util.ArrayList;
import java.util.List;

import javax.annotation.Nonnull;

import datautil.DBManager;
import datautil.DBUtil;
import datawrapper.Player;
import datawrapper.User;
import net.dv8tion.jda.api.events.interaction.command.CommandAutoCompleteInteractionEvent;
import net.dv8tion.jda.api.events.interaction.command.SlashCommandInteractionEvent;
import net.dv8tion.jda.api.hooks.ListenerAdapter;
import net.dv8tion.jda.api.interactions.commands.Command;
import net.dv8tion.jda.api.interactions.commands.OptionMapping;
import util.Hintergrund;
import util.MessageUtil;

public class unlink extends ListenerAdapter {

	@SuppressWarnings("null")
	@Override
	public void onSlashCommandInteraction(@Nonnull SlashCommandInteractionEvent event) {
		if (!event.getName().equals("unlink"))
			return;
		event.deferReply().queue();
		String title = "User-Link";

		User userexecuted = new User(event.getUser().getId());
		if (!userexecuted.isColeaderOrHigher()) {
			event.getHook()
					.editOriginalEmbeds(MessageUtil.buildEmbed(title,
							"Du musst mindestens Vize-Anführer des Clans sein, um diesen Befehl ausführen zu können.",
							MessageUtil.EmbedType.ERROR))
					.queue();
			return;
		}

		OptionMapping tagOption = event.getOption("tag");

		if (tagOption == null) {
			event.getHook().editOriginalEmbeds(
					MessageUtil.buildEmbed(title, "Der Parameter ist erforderlich!", MessageUtil.EmbedType.ERROR))
					.queue();
			return;
		}

		String tagoption = tagOption.getAsString().toUpperCase().replace("O", "0");

		ArrayList<String> taglist = new ArrayList<>();

		if (tagoption.contains(",")) {
			String[] tags = tagoption.split(",");
			for (String t : tags) {
				taglist.add(t.trim());
			}
		} else {
			taglist.add(tagoption);
		}

		Hintergrund.starte(event.getHook(), () -> {
			boolean firstTime = true;
			for (String tag : taglist) {
				Player p = new Player(tag);

				if (p.IsLinked() && p.getClanDB() != null) {
					// Wie im LOST Manager: erst aus dem Clan austragen, sonst bleibt ein
					// Mitgliedseintrag ohne Verknüpfung zurück.
					String desc = "Der Spieler mit dem Tag " + tag
							+ " ist noch in einem Clan eingetragen. Entferne ihn dort erst.";
					if (firstTime) {
						event.getHook()
								.editOriginalEmbeds(MessageUtil.buildEmbed(title, desc, MessageUtil.EmbedType.ERROR))
								.queue();
						firstTime = false;
					} else {
						event.getChannel()
								.sendMessageEmbeds(MessageUtil.buildEmbed(title, desc, MessageUtil.EmbedType.ERROR))
								.queue();
					}
				} else if (p.IsLinked()) {
					DBUtil.executeUpdate("DELETE FROM players WHERE cr_tag = ?", tag);
					String desc = "Die Verknüpfung des Spielers mit dem Tag " + tag + " wurde erfolgreich gelöscht.";
					if (firstTime) {
						event.getHook()
								.editOriginalEmbeds(MessageUtil.buildEmbed(title, desc, MessageUtil.EmbedType.SUCCESS))
								.queue();
						firstTime = false;
					} else {
						event.getChannel()
								.sendMessageEmbeds(MessageUtil.buildEmbed(title, desc, MessageUtil.EmbedType.SUCCESS))
								.queue();
					}
				} else {
					String desc = "Der Spieler mit dem Tag " + tag + " ist bereits nicht mehr verknüpft.";
					if (firstTime) {
						event.getHook()
								.editOriginalEmbeds(MessageUtil.buildEmbed(title, desc, MessageUtil.EmbedType.ERROR))
								.queue();
						firstTime = false;
					} else {
						event.getChannel()
								.sendMessageEmbeds(MessageUtil.buildEmbed(title, desc, MessageUtil.EmbedType.ERROR))
								.queue();
					}
				}
			}
		});

	}

	@SuppressWarnings("null")
	@Override
	public void onCommandAutoCompleteInteraction(@Nonnull CommandAutoCompleteInteractionEvent event) {
		if (!event.getName().equals("unlink"))
			return;

		String focused = event.getFocusedOption().getName();
		String input = event.getFocusedOption().getValue();

		if (focused.equals("tag")) {
			List<Command.Choice> choices = DBManager.getPlayerlistAutocomplete(input, DBManager.InClanType.ALL);

			event.replyChoices(choices).queue();
		}
	}

}
