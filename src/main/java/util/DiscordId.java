package util;

/** Prüft, ob ein Text eine Discord-Nutzer-ID (Snowflake) ist. */
public final class DiscordId {

	private DiscordId() {
	}

	/** Snowflakes: reine Ziffern, heute 17 bis 19 Stellen (mit Luft: 15 bis 20). */
	public static boolean istGueltig(String id) {
		return id != null && id.matches("[0-9]{15,20}");
	}
}
