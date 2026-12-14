package testhilfe;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.concurrent.CompletableFuture;

import lostcrmanager.Bot;
import net.dv8tion.jda.api.JDA;
import net.dv8tion.jda.api.entities.Guild;
import net.dv8tion.jda.api.entities.Member;
import net.dv8tion.jda.api.entities.SelfUser;
import net.dv8tion.jda.api.requests.restaction.CacheRestAction;

/**
 * Minimale JDA-Attrappe ohne jede Verbindung zu Discord: eine Gilde, in der
 * niemand Mitglied ist und es keine Rollen gibt. Reicht für alles, was nur
 * nebenbei nach Spitznamen oder Rollen fragt.
 */
public final class JdaAttrappe {

	public static final String GILDE = "1283191994767642715";

	private JdaAttrappe() {
	}

	@SuppressWarnings("unchecked")
	public static Guild einsetzen() {
		JDA jda = mock(JDA.class);
		Guild guild = mock(Guild.class);
		SelfUser self = mock(SelfUser.class);
		when(self.getId()).thenReturn("999999999999999999");
		when(jda.getSelfUser()).thenReturn(self);
		when(jda.getGuildById(anyString())).thenReturn(guild);
		CacheRestAction<Member> aktion = mock(CacheRestAction.class);
		when(aktion.submit()).thenAnswer(_ -> CompletableFuture.failedFuture(new IllegalStateException("kein Mitglied")));
		when(guild.retrieveMemberById(anyString())).thenReturn(aktion);
		Bot.setJda(jda);
		Bot.guild_id = GILDE;
		return guild;
	}
}
