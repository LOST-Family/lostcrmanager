package util;

import java.util.function.Consumer;

import net.dv8tion.jda.api.interactions.InteractionHook;

/**
 * Startet die Arbeit eines Befehls nach deferReply/deferEdit in einem eigenen
 * Thread und sorgt dafür, dass der Nutzer auch dann eine Antwort bekommt, wenn
 * die Arbeit mit einer Exception abbricht.
 *
 * Vorher lief jeder Befehl in einem nackten new Thread(...): eine
 * RuntimeException (etwa ApiUnavailableException bei Wartung/5xx der
 * Clash-Royale-API oder JSONException bei fehlendem Feld) beendete den Thread still, der
 * Nutzer sah bis zum Ablauf der Interaktion (15 min) „denkt nach …“.
 */
public final class Hintergrund {

	static final String FEHLERTEXT = "Beim Ausführen ist ein Fehler aufgetreten. Möglicherweise ist die "
			+ "Clash-Royale-API gerade nicht erreichbar. Bitte versuche es später erneut.";

	private Hintergrund() {
	}

	/** Arbeit im eigenen Thread; bei Fehler wird die Originalantwort durch eine Fehlermeldung ersetzt. */
	public static void starte(InteractionHook hook, Runnable arbeit) {
		thread(hook, arbeit).start();
	}

	/** Wie {@link #starte(InteractionHook, Runnable)}, mit Thread-Namen für Logs. */
	public static void starte(InteractionHook hook, String name, Runnable arbeit) {
		Thread t = thread(hook, arbeit);
		t.setName(name);
		t.start();
	}

	private static Thread thread(InteractionHook hook, Runnable arbeit) {
		return new Thread(() -> fuehreAus(arbeit, text -> hook
				.editOriginalEmbeds(MessageUtil.buildEmbed("Fehler", text, MessageUtil.EmbedType.ERROR))
				.queue(null, f -> System.err.println("Fehlermeldung an Discord gescheitert: " + f.getMessage()))));
	}

	/**
	 * Führt die Arbeit aus und meldet jeden Abbruch (auch Error) über
	 * meldeFehler. Ein VirtualMachineError (OOM, StackOverflow) wird nach der
	 * Meldung weitergeworfen.
	 */
	static void fuehreAus(Runnable arbeit, Consumer<String> meldeFehler) {
		try {
			arbeit.run();
		} catch (Throwable t) {
			System.err.println("Befehl abgebrochen: " + t);
			t.printStackTrace();
			try {
				meldeFehler.accept(FEHLERTEXT);
			} catch (Throwable t2) {
				System.err.println("Fehlermeldung nicht zustellbar: " + t2);
			}
			if (t instanceof VirtualMachineError vme) {
				throw vme;
			}
		}
	}
}
