package dev.minigames;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;

import dev.minigames.game.Games;
import dev.minigames.mc.Mc;
import dev.minigames.ui.MenuScreen;
import dev.minigames.ui.SnakeScreen;
import dev.minigames.ui.UpdraftScreen;

/**
 * Screenshot check for CI, on only with -Dminigames.smoketest=true (never in normal play): once the
 * game has loaded it opens each menu tab and the game screens against the computer, then (where
 * the build supports it) makes a throwaway creative world for the in-world features. It saves a
 * screenshot of each step, then quits. It stays offline: no relay, no update check.
 */
public final class SmokeTest {
	public static final boolean ON = Boolean.getBoolean("minigames.smoketest");
	/** Ticks to wait for the title screen, then between steps (open animations take well under a second). */
	private static final int STARTUP_TICKS = 200, STEP_TICKS = 40;

	/** Each step returns true when it's done; the next one starts STEP_TICKS later. */
	private static final List<BooleanSupplier> STEPS = new ArrayList<>();
	private static int tick, next = STARTUP_TICKS, index, waited;
	private static MenuScreen menu;

	private SmokeTest() {
	}

	private static void step(Runnable r) {
		STEPS.add(() -> {
			r.run();
			return true;
		});
	}

	private static void shot(String name) {
		step(() -> {
			MinigamesClient.LOGGER.info("Minigames smoke test: screenshot {}", name);
			Mc.screenshot("minigames-" + name);
		});
	}

	private static void game(dev.minigames.game.MiniGame g, String name) {
		step(() -> MinigamesClient.state().startVsAi(g, 1));
		shot(name);
	}

	static {
		step(() -> Mc.setScreen(menu = new MenuScreen()));
		shot("menu-first");
		step(() -> menu.showTab(0));
		shot("menu-play");
		step(() -> menu.showTab(2));
		shot("menu-scoreboard");
		step(() -> menu.showTab(3));
		shot("menu-chat");
		step(() -> menu.showTab(4));
		shot("menu-settings");
		game(Games.TIC_TAC_TOE, "tictactoe");
		game(Games.CONNECT_4, "connect4");
		game(Games.ROCK_PAPER_SCISSORS, "rps");
		game(Games.BLACKJACK, "blackjack");
		game(Games.CHESS, "chess");
		game(Games.WORDWEAVE, "wordweave");
		game(Games.COLORBURST, "colorburst");
		game(Games.BATTLESHIP, "battleship");
		step(() -> Mc.setScreen(new UpdraftScreen()));
		shot("updraft");
		step(() -> Mc.setScreen(new SnakeScreen()));
		shot("snake");

		// in a world: the HUD pieces, James Mode and the chat switch
		STEPS.add(() -> {
			Mc.setScreen(null);
			if (!Mc.openTestWorld()) {
				MinigamesClient.LOGGER.info("Minigames smoke test: no test world on this build, skipping the in-world steps");
				index = STEPS.size() - 2; // straight to "done"
			}
			return true;
		});
		STEPS.add(() -> Mc.inWorld() && Mc.screen() == null || ++waited > 2400); // up to two minutes to load
		shot("world");
		step(() -> MinigamesClient.config().jamesMode = true);
		shot("james-mode");
		step(() -> {
			MinigamesClient.config().jamesMode = false;
			MinigamesClient.config().pinnedOverlay = true;
			MinigamesClient.state().startVsAi(Games.TIC_TAC_TOE, 1);
		});
		step(() -> Mc.setScreen(null)); // the match stays pinned on the HUD
		step(() -> MinigamesClient.state().notice("Smoke test", "A notice pops up here", 0xFF3DDC97));
		shot("pinned-and-notice");
		step(() -> Mc.openChat());
		shot("chat-switch");
		step(() -> MinigamesClient.chat("a line from the mod in Minecraft's chat"));
		shot("chat-line");

		STEPS.add(() -> true); // marker the no-world path jumps to
		step(() -> {
			MinigamesClient.LOGGER.info("Minigames smoke test: done");
			Mc.quit();
		});
	}

	static void tick() {
		if (!ON || index >= STEPS.size()) return;
		if (++tick < next) return;
		try {
			if (!STEPS.get(index).getAsBoolean()) return; // still waiting
		} catch (Throwable t) {
			MinigamesClient.LOGGER.error("Minigames smoke test: step {} failed", index, t);
		}
		index++;
		next = tick + STEP_TICKS;
	}
}
