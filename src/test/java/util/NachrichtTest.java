package util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.RETURNS_SELF;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Collections;
import java.util.List;
import java.util.Set;

import org.json.JSONObject;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import lostcrmanager.Bot;
import net.dv8tion.jda.api.JDA;
import net.dv8tion.jda.api.entities.channel.middleman.MessageChannel;
import net.dv8tion.jda.api.requests.restaction.MessageCreateAction;
import util.AutomatikHilfe.Mitschrift;

/** Nachrichten der Automatiken: Stückelung und eng gesetzte Pings. */
class NachrichtTest {

	@AfterEach
	void zurueck() {
		Nachricht.setzeAusgang(new Nachricht.Discord());
		Bot.setJda(null);
	}

	@Test
	void teiltAnZeilengrenzenUnter1900() {
		StringBuilder sb = new StringBuilder();
		for (int i = 0; i < 200; i++) {
			sb.append("Zeile ").append(i).append(" ").append("x".repeat(30)).append("\n");
		}
		List<String> t = Nachricht.teile(sb.toString());
		assertTrue(t.size() >= 4, "" + t.size());
		for (String s : t) {
			assertTrue(s.length() <= Nachricht.STUECK, "" + s.length());
		}
		assertEquals(sb.toString().replace("\n", ""), String.join("", t).replace("\n", ""));
		// eine einzelne Riesenzeile wird hart geteilt
		List<String> r = Nachricht.teile("y".repeat(5000));
		assertTrue(r.stream().allMatch(s -> s.length() <= Nachricht.STUECK + 1));
		// genau ein oder zwei volle Stücke: nie ein leeres Teil (Discord lehnt leere Nachrichten ab)
		for (String text : List.of("y".repeat(Nachricht.STUECK), "y".repeat(2 * Nachricht.STUECK),
				"a\n" + "y".repeat(Nachricht.STUECK) + "\nb")) {
			assertTrue(Nachricht.teile(text).stream().noneMatch(String::isEmpty), Nachricht.teile(text).toString());
		}
	}

	@Test
	void pingtNurErlaubteUndNurImStueckMitDerErwaehnung() {
		Mitschrift m = AutomatikHilfe.mitschreiben();
		StringBuilder sb = new StringBuilder("<@111111111111111111> oben\n");
		for (int i = 0; i < 80; i++) {
			sb.append("<@222222222222222222> Zeile ").append(i).append(" ").append("z".repeat(20)).append("\n");
		}
		sb.append("<@333333333333333333> unten @everyone\n");
		Nachricht.sende("k", sb.toString(), "111111111111111111", "333333333333333333");
		assertTrue(m.alle.size() >= 2);
		assertEquals(Set.of("111111111111111111"), m.alle.get(0).pings());
		assertEquals(Set.of("333333333333333333"), m.alle.get(m.alle.size() - 1).pings());
		for (AutomatikHilfe.Gesendet g : m.alle) {
			assertTrue(!g.pings().contains("222222222222222222"));
		}
	}

	@Test
	void restWegSchicktLeereParseListe() {
		JSONObject j = Nachricht.erwaehnungen(Set.of("552418496768901122"));
		assertEquals(0, j.getJSONArray("parse").length());
		assertEquals("552418496768901122", j.getJSONArray("users").getString(0));
	}

	@Test
	void jdaWegSetztAllowedMentionsEng() {
		JDA jda = mock(JDA.class);
		MessageChannel k = mock(MessageChannel.class);
		MessageCreateAction a = mock(MessageCreateAction.class, RETURNS_SELF);
		when(jda.getChannelById(eq(MessageChannel.class), anyString())).thenReturn(k);
		when(k.sendMessage(any(CharSequence.class))).thenReturn(a);
		Bot.setJda(jda);
		new Nachricht.Discord().text("1414609832215838831", "<@552418496768901122> hallo", Set.of("552418496768901122"));
		verify(a).setAllowedMentions(Collections.emptyList());
		verify(a).mentionUsers(new String[] { "552418496768901122" });
		verify(a).queue(any(), any());
	}
}
