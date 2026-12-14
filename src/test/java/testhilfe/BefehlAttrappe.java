package testhilfe;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.withSettings;

import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import org.mockito.Mockito;
import org.mockito.invocation.InvocationOnMock;
import org.mockito.stubbing.Answer;

import gnu.trove.map.hash.TLongObjectHashMap;
import net.dv8tion.jda.api.entities.IMentionable;
import net.dv8tion.jda.api.entities.MessageEmbed;
import net.dv8tion.jda.api.entities.channel.unions.MessageChannelUnion;
import net.dv8tion.jda.api.events.interaction.command.SlashCommandInteractionEvent;
import net.dv8tion.jda.api.interactions.InteractionHook;
import net.dv8tion.jda.api.interactions.commands.OptionMapping;
import net.dv8tion.jda.api.utils.data.DataObject;

/**
 * Slash-Befehl ohne Discord: ein Event mit Name, ausführendem Nutzer und
 * Optionen. Alles, was der Befehl an Discord schicken würde (Embeds an den
 * Hook oder in den Kanal), wird als Beschreibungstext mitgeschrieben; jede
 * RestAction ist eine stumme Attrappe (queue() tut nichts).
 */
public final class BefehlAttrappe {

	/** Beschreibungen aller gesendeten/bearbeiteten Embeds, in Reihenfolge. */
	public final List<String> embeds = new CopyOnWriteArrayList<>();
	/** Reine Textnachrichten (sendMessage). */
	public final List<String> texte = new CopyOnWriteArrayList<>();
	public final SlashCommandInteractionEvent event;
	/** Nur bei {@link #modal(String, String, Map)} gesetzt. */
	public net.dv8tion.jda.api.events.interaction.ModalInteractionEvent modalEvent;

	private final Answer<Object> sammler = this::antworte;

	public BefehlAttrappe(String name, String nutzerId, Map<String, Object> optionen) {
		event = mock(SlashCommandInteractionEvent.class, withSettings().defaultAnswer(sammler));
		InteractionHook hook = mock(InteractionHook.class, withSettings().defaultAnswer(sammler));
		MessageChannelUnion kanal = mock(MessageChannelUnion.class, withSettings().defaultAnswer(sammler));
		net.dv8tion.jda.api.entities.User nutzer = mock(net.dv8tion.jda.api.entities.User.class);
		Mockito.when(nutzer.getId()).thenReturn(nutzerId);
		doAnswer(_ -> name).when(event).getName();
		doAnswer(_ -> nutzer).when(event).getUser();
		doAnswer(_ -> hook).when(event).getHook();
		doAnswer(_ -> kanal).when(event).getChannel();
		doAnswer(inv -> option(inv.getArgument(0), optionen.get(inv.<String>getArgument(0)))).when(event)
				.getOption(anyString());
	}

	/** Abgeschicktes Formular (Modal) mit Feldwerten. */
	public static BefehlAttrappe modal(String modalId, String nutzerId, Map<String, String> werte) {
		BefehlAttrappe b = new BefehlAttrappe("", nutzerId, Map.of());
		var m = mock(net.dv8tion.jda.api.events.interaction.ModalInteractionEvent.class,
				withSettings().defaultAnswer(b.sammler));
		InteractionHook hook = b.event.getHook();
		MessageChannelUnion kanal = b.event.getChannel();
		net.dv8tion.jda.api.entities.User nutzer = b.event.getUser();
		doAnswer(_ -> modalId).when(m).getModalId();
		doAnswer(_ -> nutzer).when(m).getUser();
		doAnswer(_ -> hook).when(m).getHook();
		doAnswer(_ -> kanal).when(m).getChannel();
		doAnswer(inv -> {
			String wert = werte.get(inv.<String>getArgument(0));
			if (wert == null) {
				return null;
			}
			var mapping = mock(net.dv8tion.jda.api.interactions.modals.ModalMapping.class);
			Mockito.when(mapping.getAsString()).thenReturn(wert);
			return mapping;
		}).when(m).getValue(anyString());
		b.modalEvent = m;
		return b;
	}

	private static OptionMapping option(String name, Object wert) {
		if (wert == null) {
			return null;
		}
		if (wert instanceof IMentionable m) {
			String id = m.getId();
			OptionMapping o = mock(OptionMapping.class);
			Mockito.when(o.getAsMentionable()).thenReturn(m);
			Mockito.when(o.getAsString()).thenReturn(id);
			if (m instanceof net.dv8tion.jda.api.entities.channel.unions.GuildChannelUnion k) {
				Mockito.when(o.getAsChannel()).thenReturn(k);
			}
			return o;
		}
		int typ = wert instanceof Integer || wert instanceof Long ? 4 : wert instanceof Boolean ? 5 : 3;
		DataObject daten = DataObject.empty().put("type", typ).put("name", name).put("value", wert);
		return new OptionMapping(daten, new TLongObjectHashMap<>(), null, null);
	}

	/** Ein Nutzer als Mentionable (für user-Optionen). */
	public static net.dv8tion.jda.api.entities.User nutzer(String id) {
		net.dv8tion.jda.api.entities.User u = mock(net.dv8tion.jda.api.entities.User.class);
		Mockito.when(u.getId()).thenReturn(id);
		return u;
	}

	/** Ein Kanal als Option (für channel-Optionen). */
	public static net.dv8tion.jda.api.entities.channel.unions.GuildChannelUnion kanal(String id) {
		var k = mock(net.dv8tion.jda.api.entities.channel.unions.GuildChannelUnion.class);
		Mockito.when(k.getId()).thenReturn(id);
		return k;
	}

	private Object antworte(InvocationOnMock inv) throws Throwable {
		for (Object a : inv.getArguments()) {
			sammle(a);
		}
		Class<?> rt = inv.getMethod().getReturnType();
		if (rt == void.class) {
			return null;
		}
		// Fluent-Builder (setEmbeds, addFiles, …) geben sich selbst zurück; der
		// generische Rückgabetyp ist sonst nur die gelöschte Oberklasse.
		if (rt.isInstance(inv.getMock())) {
			return inv.getMock();
		}
		if (rt.isInterface() || (!rt.isPrimitive() && !Modifier.isFinal(rt.getModifiers())
				&& rt.getName().startsWith("net.dv8tion"))) {
			return mock(rt, withSettings().defaultAnswer(sammler));
		}
		return Mockito.RETURNS_DEFAULTS.answer(inv);
	}

	private void sammle(Object a) {
		if (a instanceof MessageEmbed e) {
			embeds.add(e.getDescription());
		} else if (a instanceof MessageEmbed[] es) {
			for (MessageEmbed e : es) {
				embeds.add(e.getDescription());
			}
		} else if (a instanceof Collection<?> c) {
			for (Object o : c) {
				sammle(o);
			}
		} else if (a instanceof CharSequence s) {
			texte.add(s.toString());
		}
	}

	/** Wartet (höchstens 10 s), bis mindestens n Embeds gesendet wurden – Befehle arbeiten im Hintergrund. */
	public List<String> warte(int n) {
		long ende = System.currentTimeMillis() + 10_000;
		while (embeds.size() < n && System.currentTimeMillis() < ende) {
			try {
				Thread.sleep(20);
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
				break;
			}
		}
		return new ArrayList<>(embeds);
	}

	/** Letzte Embed-Beschreibung nach dem Warten auf mindestens eine. */
	public String letzte() {
		List<String> l = warte(1);
		return l.isEmpty() ? null : l.get(l.size() - 1);
	}
}
