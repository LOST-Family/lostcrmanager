package commands.links;

import java.util.List;

import javax.annotation.Nonnull;

import commands.wins.wins;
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

public class relink extends ListenerAdapter {

    @Override
    public void onSlashCommandInteraction(@Nonnull SlashCommandInteractionEvent event) {
        if (!event.getName().equals("relink"))
            return;
        event.deferReply().queue();

        Hintergrund.starte(event.getHook(), "RelinkCommand-" + event.getUser().getId(), () -> {
            String title = "User-Link";

            User userexecuted = new User(event.getUser().getId());
            if (!userexecuted.isColeaderOrHigher()) {
                event.getHook()
                        .editOriginalEmbeds(MessageUtil.buildEmbed(title,
                                "Du musst mindestens Vize-Anführer eines Clans sein, um diesen Befehl ausführen zu können.",
                                MessageUtil.EmbedType.ERROR))
                        .queue();
                return;
            }

            OptionMapping tagOption = event.getOption("tag");
            OptionMapping useroption = event.getOption("user");
            OptionMapping useridoption = event.getOption("userid");

            if (tagOption == null || (useroption == null && useridoption == null)) {
                event.getHook()
                        .editOriginalEmbeds(MessageUtil.buildEmbed(title,
                                "Der Tag und einer der anderen Parameter ist erforderlich!",
                                MessageUtil.EmbedType.ERROR))
                        .queue();
                return;
            }

            String tag = tagOption.getAsString().toUpperCase().replace("O", "0");
            if (!tag.startsWith("#")) {
                tag = "#" + tag;
            }
            String userid;
            if (useroption != null) {
                userid = useroption.getAsMentionable().getId();
            } else if (useridoption != null) {
                userid = useridoption.getAsString().trim();
            } else {
                userid = "";
            }
            // Nur echte Nutzer: vorher landeten Rollen (user ist MENTIONABLE) oder Freitext
            // wie „<@123…>“ als discord_id in players.
            if ((useroption != null && useroption.getAsMentionable() instanceof net.dv8tion.jda.api.entities.Role)
                    || !util.DiscordId.istGueltig(userid)) {
                event.getHook().editOriginalEmbeds(MessageUtil.buildEmbed(title,
                        "Bitte einen Discord-Nutzer bzw. eine gültige Nutzer-ID (nur Ziffern) angeben, keine Rolle.",
                        MessageUtil.EmbedType.ERROR)).queue();
                return;
            }

            Player p = new Player(tag);

            if (p.AccExists()) {
                if (p.IsLinked()) {
                    DBUtil.executeUpdate("UPDATE players SET discord_id = ? WHERE cr_tag = ?", userid, tag);

                    // Save initial wins data for the newly linked player (async like in link.java)
                    final String finalTag = tag;
                    Thread saveWinsThread = new Thread(() -> {
                        wins.savePlayerWins(finalTag);
                    });
                    saveWinsThread.setDaemon(true);
                    saveWinsThread.start();

                    Player player = new Player(tag);
                    String desc = "Der Spieler " + MessageUtil.unformat(player.getInfoStringAPI())
                            + " wurde erfolgreich mit dem User <@" + userid + "> verknüpft.";
                    event.getHook()
                            .editOriginalEmbeds(MessageUtil.buildEmbed(title, desc, MessageUtil.EmbedType.SUCCESS))
                            .queue();
                    MessageUtil.sendUserPingHidden(event.getChannel(), userid);
                } else {
                    String desc = "Der Spieler ist nicht verknüpft. Bitte verwende normal ``/link``.";
                    event.getHook().editOriginalEmbeds(MessageUtil.buildEmbed(title, desc, MessageUtil.EmbedType.ERROR))
                            .queue();
                }
            } else {
                String desc = "Der Spieler mit dem Tag " + tag
                        + " existiert nicht oder es ist ein API-Fehler aufgetreten.";
                event.getHook().editOriginalEmbeds(MessageUtil.buildEmbed(title, desc, MessageUtil.EmbedType.ERROR))
                        .queue();
            }
        });

    }

    @SuppressWarnings("null")
    @Override
    public void onCommandAutoCompleteInteraction(@Nonnull CommandAutoCompleteInteractionEvent event) {
        if (!event.getName().equals("relink"))
            return;

        new Thread(() -> {
            String focused = event.getFocusedOption().getName();
            String input = event.getFocusedOption().getValue();

            if (focused.equals("tag")) {
                List<Command.Choice> choices = DBManager.getPlayerlistAutocomplete(input, DBManager.InClanType.ALL);

                event.replyChoices(choices).queue(_ -> {
                }, _ -> {
                });
            }
        }, "RelinkAutocomplete-" + event.getUser().getId()).start();
    }

}
