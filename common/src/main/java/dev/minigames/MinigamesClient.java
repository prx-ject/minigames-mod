package dev.minigames;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import dev.minigames.chat.ItemShare;
import dev.minigames.mc.Keys;
import dev.minigames.mc.Mc;
import dev.minigames.net.RelayConnection;
import dev.minigames.ui.MenuScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.network.chat.TextColor;

/**
 * The mod's shared core. The mod never talks to the Minecraft server, only to the relay. Each
 * Minecraft version has its own entry point in dev.minigames.mc (Fabric for 26.3, Forge for
 * 1.20.1) that registers key binds, the HUD and events, then calls into here.
 */
public final class MinigamesClient {
	public static final String MOD_ID = "minigames";
	public static final Logger LOGGER = LoggerFactory.getLogger("Minigames");

	private static MinigamesConfig config;
	private static final RelayConnection CONNECTION = new RelayConnection();
	private static final MinigamesState STATE = new MinigamesState();

	private MinigamesClient() {
	}

	/** Loads settings and data. Called once by the entry point while the game starts. */
	public static void init() {
		config = MinigamesConfig.load();
		dev.minigames.ui.Theme.applyConfig(config);
		Stats.load();
		dev.minigames.game.WordweaveDictionary.preload();
	}

	/** The game finished starting: connect to the relay and check for updates. */
	public static void onStarted() {
		Pranks.restoreVideo();
		if (SmokeTest.ON) return; // the screenshot check stays offline
		reconnect();
		Updater.onStarted();
	}

	public static void onStopping() {
		JamesTime.onQuit();
		dev.minigames.music.MusicPlayer.stop();
		CONNECTION.stop();
	}

	/** Once per client tick, after the game's own tick. */
	public static void tick() {
		CONNECTION.drain();
		runDue();
		STATE.tick();
		JamesTime.tick();
		dev.minigames.ai.Bots.tick();
		BackgroundInput.tick();
		Pranks.tick();
		dev.minigames.ui.Overlay.tick();
		Updater.tick();
		SmokeTest.tick();
	}

	// ----- key binds (the entry point reads the keys and calls these) -----

	public static void onOpenKey() {
		if (Mc.screen() == null) Mc.setScreen(new MenuScreen());
	}

	public static void onChatKey() {
		if (Mc.screen() == null) Mc.setScreen(MenuScreen.chat());
	}

	public static void onFocusKey() {
		if (Mc.screen() == null) dev.minigames.ui.Overlay.focus();
	}

	public static void onShowItemKey() {
		if (Mc.screen() == null) ItemShare.onKey();
	}

	/** Connects (or reconnects) using the current config. */
	public static void reconnect() {
		CONNECTION.start(config.host(), config.port(), config.key, Mc.userName(), Mc.profileId());
	}

	public static MinigamesConfig config() {
		return config;
	}

	public static RelayConnection connection() {
		return CONNECTION;
	}

	public static MinigamesState state() {
		return STATE;
	}

	private record Later(long at, long seq, Runnable task) {
	}

	private static final java.util.List<Later> LATER = new java.util.ArrayList<>();
	private static final java.util.Queue<Runnable> FROM_WORKERS = new java.util.concurrent.ConcurrentLinkedQueue<>();
	private static long laterSeq;

	/** Runs a task on the game thread after a delay (0 = next tick). Tasks due together run in the order they were added. */
	public static void runLater(long delayMs, Runnable task) {
		LATER.add(new Later(now() + Math.max(0, delayMs), laterSeq++, task));
	}

	/** Hands a task from a background thread to the game thread. */
	public static void onGameThread(Runnable task) {
		FROM_WORKERS.add(task);
	}

	private static void runDue() {
		Runnable r;
		while ((r = FROM_WORKERS.poll()) != null) r.run();
		if (LATER.isEmpty()) return;
		long t = now();
		java.util.List<Later> due = new java.util.ArrayList<>();
		LATER.removeIf(l -> {
			if (l.at() <= t) {
				due.add(l);
				return true;
			}
			return false;
		});
		due.sort(java.util.Comparator.comparingLong(Later::at).thenComparingLong(Later::seq));
		for (Later l : due) {
			try {
				l.task().run();
			} catch (Exception e) {
				LOGGER.error("Minigames: error in a scheduled task", e);
			}
		}
	}

	/** Milliseconds from a steady clock, for animations and timeouts. */
	public static long now() {
		return System.nanoTime() / 1_000_000L;
	}

	public static String openKeyName() {
		return Keys.openName();
	}

	/** "press K" for the chat key when it's bound, otherwise the menu key. */
	public static String chatKeyHint() {
		return Keys.chatHint();
	}

	public static String focusKeyName() {
		return Keys.focusName();
	}

	/** Key bind toggle for James Mode or James Mode but WORSE. The two are either/or, as in Settings. */
	public static void toggleJames(boolean worse) {
		if (config == null) return;
		// a prank from an admin: the key just ends it
		if (MinigamesConfig.endPrank()) {
			chat("James Mode prank switched off");
			return;
		}
		boolean on;
		if (worse) {
			config.jamesWorse = !config.jamesWorse;
			if (config.jamesWorse) config.jamesMode = false;
			on = config.jamesWorse;
		} else {
			config.jamesMode = !config.jamesMode;
			if (config.jamesMode) config.jamesWorse = false;
			on = config.jamesMode;
		}
		config.save();
		chat((worse ? "James Mode but WORSE " : "James Mode ") + (on ? "on" : "off"));
	}

	public static void chat(String text) {
		if (!Mc.inWorld()) return;
		Component prefix = Component.literal("[Gamblin Time] ").withStyle(Style.EMPTY.withColor(TextColor.fromRgb(0x9178FF)));
		Mc.addChat(Component.empty().append(prefix).append(Component.literal(text)));
	}

}
