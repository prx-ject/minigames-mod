package dev.minigames;

import com.google.gson.JsonObject;

import net.minecraft.client.Minecraft;

/**
 * Counts how long James Mode (either kind) is on while playing, for the james_time leaderboard.
 * Time counts only in a world, with James Mode on and the game not paused. The total is kept in the
 * config so it shows offline; seconds the relay hasn't had yet wait in {@code jamesUnsent}.
 *
 * <p>The relay caps each report to the time since our last one plus 5 s, so we report about once a
 * minute (and when leaving a world or quitting), never more than the time that has passed. A
 * backlog from offline play drains at that rate. Game thread only, apart from {@link #onQuit}.
 */
public final class JamesTime {
	public static final String BOARD = "james_time";
	private static final long REPORT_EVERY_MS = 60_000;
	private static final long SAVE_EVERY_MS = 60_000;

	/** When the last counted tick ran (-1: not counting). */
	private static long lastTick = -1;
	/** Counted milliseconds not yet a whole second. */
	private static long carryMs;
	/** When the relay's clock for our reports last started (connect or last report). */
	private static long lastReportAt = MinigamesClient.now();
	private static long lastSaveAt = MinigamesClient.now();
	private static boolean dirty;
	private static boolean wasInWorld;

	private JamesTime() {
	}

	public static void tick() {
		Minecraft mc = Minecraft.getInstance();
		MinigamesConfig cfg = MinigamesClient.config();
		if (cfg == null) return;
		long now = MinigamesClient.now();
		boolean inWorld = mc.player != null;
		// on a server the Esc menu doesn't pause the game, but it doesn't count as playing either
		boolean counting = inWorld && MinigamesConfig.james() && !mc.isPaused()
				&& !(dev.minigames.mc.Mc.screen() instanceof net.minecraft.client.gui.screens.PauseScreen);
		if (counting && lastTick >= 0) {
			// a long hitch counts as at most a second
			carryMs += Math.min(1000, Math.max(0, now - lastTick));
			if (carryMs >= 1000) {
				long s = carryMs / 1000;
				carryMs %= 1000;
				cfg.jamesSeconds += s;
				cfg.jamesUnsent += s;
				dirty = true;
			}
		}
		lastTick = counting ? now : -1;

		if (wasInWorld && !inWorld) {
			report(false);
			save();
		}
		wasInWorld = inWorld;
		if (now - lastReportAt >= REPORT_EVERY_MS) report(false);
		if (dirty && now - lastSaveAt >= SAVE_EVERY_MS) save();
	}

	/** The relay accepted us: its clock for our reports starts now. */
	static void onConnected() {
		lastReportAt = MinigamesClient.now();
	}

	/** The game is closing: one last report (waits briefly for it to go out) and save. */
	public static void onQuit() {
		report(true);
		save();
	}

	/** Seconds played with James Mode on, on this computer. */
	public static long localSeconds() {
		MinigamesConfig cfg = MinigamesClient.config();
		return cfg == null ? 0 : cfg.jamesSeconds;
	}

	/** Sends what the relay will accept of the unsent seconds. */
	private static void report(boolean blocking) {
		MinigamesConfig cfg = MinigamesClient.config();
		if (cfg == null || cfg.jamesUnsent <= 0) return;
		if (!MinigamesClient.state().leaderboards().supported()) return; // offline, or a relay without the board
		long now = MinigamesClient.now();
		// the relay allows (time since our last report) + 5 s; keep a second of margin
		long allowed = (now - lastReportAt) / 1000 + 4;
		long amount = Math.min(cfg.jamesUnsent, allowed);
		if (amount <= 0) return;
		JsonObject m = new JsonObject();
		m.addProperty("t", "stat_add");
		m.addProperty("board", BOARD);
		m.addProperty("amount", amount);
		if (blocking) MinigamesClient.connection().sendNow(m, 500);
		else MinigamesClient.connection().send(m);
		cfg.jamesUnsent -= amount;
		lastReportAt = now;
		dirty = true;
	}

	private static void save() {
		MinigamesConfig cfg = MinigamesClient.config();
		if (cfg == null || !dirty) return;
		cfg.save();
		dirty = false;
		lastSaveAt = MinigamesClient.now();
	}
}
