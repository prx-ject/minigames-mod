package dev.minigames;

import java.util.ArrayList;
import java.util.List;

import dev.minigames.game.Games;
import dev.minigames.mc.Mc;
import dev.minigames.ui.MenuScreen;
import dev.minigames.ui.SnakeScreen;
import dev.minigames.ui.UpdraftScreen;

/**
 * Screenshot check for CI, on only with -Dminigames.smoketest=true (never in normal play): once the
 * game has loaded it opens each menu tab and a few game screens against the computer, saves a
 * screenshot of each, then quits. It stays offline: no relay, no update check.
 */
public final class SmokeTest {
	public static final boolean ON = Boolean.getBoolean("minigames.smoketest");
	/** Ticks to wait for the title screen, then between steps (open animations take well under a second). */
	private static final int STARTUP_TICKS = 200, STEP_TICKS = 40;

	private static final List<Runnable> STEPS = new ArrayList<>();
	private static int tick, next = STARTUP_TICKS, index;
	private static MenuScreen menu;

	private SmokeTest() {
	}

	static {
		STEPS.add(() -> Mc.setScreen(menu = new MenuScreen()));
		STEPS.add(() -> shot("menu-first"));
		STEPS.add(() -> menu.showTab(0));
		STEPS.add(() -> shot("menu-play"));
		STEPS.add(() -> menu.showTab(2));
		STEPS.add(() -> shot("menu-scoreboard"));
		STEPS.add(() -> menu.showTab(3));
		STEPS.add(() -> shot("menu-chat"));
		STEPS.add(() -> menu.showTab(4));
		STEPS.add(() -> shot("menu-settings"));
		STEPS.add(() -> MinigamesClient.state().startVsAi(Games.TIC_TAC_TOE, 1));
		STEPS.add(() -> shot("tictactoe"));
		STEPS.add(() -> MinigamesClient.state().startVsAi(Games.CONNECT_4, 1));
		STEPS.add(() -> shot("connect4"));
		STEPS.add(() -> MinigamesClient.state().startVsAi(Games.ROCK_PAPER_SCISSORS, 1));
		STEPS.add(() -> shot("rps"));
		STEPS.add(() -> MinigamesClient.state().startVsAi(Games.BLACKJACK, 1));
		STEPS.add(() -> shot("blackjack"));
		STEPS.add(() -> MinigamesClient.state().startVsAi(Games.CHESS, 1));
		STEPS.add(() -> shot("chess"));
		STEPS.add(() -> MinigamesClient.state().startVsAi(Games.WORDWEAVE, 1));
		STEPS.add(() -> shot("wordweave"));
		STEPS.add(() -> MinigamesClient.state().startVsAi(Games.COLORBURST, 1));
		STEPS.add(() -> shot("colorburst"));
		STEPS.add(() -> MinigamesClient.state().startVsAi(Games.BATTLESHIP, 1));
		STEPS.add(() -> shot("battleship"));
		STEPS.add(() -> Mc.setScreen(new UpdraftScreen()));
		STEPS.add(() -> shot("updraft"));
		STEPS.add(() -> Mc.setScreen(new SnakeScreen()));
		STEPS.add(() -> shot("snake"));
		STEPS.add(() -> {
			MinigamesClient.LOGGER.info("Minigames smoke test: done");
			Mc.quit();
		});
	}

	private static void shot(String name) {
		MinigamesClient.LOGGER.info("Minigames smoke test: screenshot {}", name);
		Mc.screenshot("minigames-" + name);
	}

	static void tick() {
		if (!ON || index >= STEPS.size()) return;
		if (++tick < next) return;
		next = tick + STEP_TICKS;
		try {
			STEPS.get(index++).run();
		} catch (Throwable t) {
			MinigamesClient.LOGGER.error("Minigames smoke test: step {} failed", index - 1, t);
		}
	}
}
