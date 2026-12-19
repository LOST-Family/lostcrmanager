package lostcrmanager;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import datawrapper.Player.RoleType;

class ReminderPingTest {

	@Test
	void fuehrungWirdNichtGepingt() {
		assertTrue(Bot.ohnePing(RoleType.LEADER));
		assertTrue(Bot.ohnePing(RoleType.COLEADER));
	}

	@Test
	void alleAnderenWerdenGepingt() {
		assertFalse(Bot.ohnePing(RoleType.ELDER));
		assertFalse(Bot.ohnePing(RoleType.MEMBER));
		assertFalse(Bot.ohnePing(RoleType.ADMIN));
		assertFalse(Bot.ohnePing(RoleType.NOTINCLAN));
		assertFalse(Bot.ohnePing(null));
	}
}
