package lostcrmanager;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import datawrapper.Player.RoleType;

class ReminderPingTest {

	@Test
	void fuehrungWirdNichtGepingt() {
		assertTrue(Bot.ohnePing(RoleType.LEADER, "1"));
		assertTrue(Bot.ohnePing(RoleType.COLEADER, null));
	}

	@Test
	void alleAnderenWerdenGepingt() {
		assertFalse(Bot.ohnePing(RoleType.ELDER, "1"));
		assertFalse(Bot.ohnePing(RoleType.MEMBER, "1"));
		assertFalse(Bot.ohnePing(RoleType.ADMIN, "1"));
		assertFalse(Bot.ohnePing(RoleType.NOTINCLAN, "1"));
		assertFalse(Bot.ohnePing(null, "1"));
	}

	@Test
	void pixelWirdAuchAlsFuehrungGepingt() {
		assertFalse(Bot.ohnePing(RoleType.LEADER, "326398089298444290"));
		assertFalse(Bot.ohnePing(RoleType.COLEADER, "326398089298444290"));
		assertTrue(Bot.ohnePing(RoleType.COLEADER, "326398089298444291"));
	}
}
