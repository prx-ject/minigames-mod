package dev.minigames;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

import net.fabricmc.loader.api.FabricLoader;

/** Settings stored in config/minigames.json. */
public final class MinigamesConfig {
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
	private static final Path FILE = FabricLoader.getInstance().getConfigDir().resolve("minigames.json");

	/** The shared relay everyone connects to unless they set another one in Settings. */
	public static final String DEFAULT_RELAY = "208.92.232.224:25566";

	/** Relay address as host:port, for example play.example.com:25590. Blank falls back to DEFAULT_RELAY. */
	public String relay = DEFAULT_RELAY;
	/** Optional password, must match the relay's key. */
	public String key = "";

	// "While a game is open" toggles, all off by default.
	/** Movement keys (walk, jump, sneak, sprint) keep working while a Minigames screen is open. */
	public boolean moveWhilePlaying = false;
	/** Left/right click outside the panel attacks / uses the held item. */
	public boolean attackOutside = false;
	/** Lighter backdrop behind Minigames screens. */
	public boolean clearBackdrop = false;
	/** Closing a game screen keeps the match pinned as a small live view over the world. */
	public boolean pinnedOverlay = false;
	/** Look for a newer release on GitHub when the game starts, and ask whether to install it. */
	public boolean checkUpdates = true;
	/** "Skip this version" on the update prompt: no prompt at launch for exactly this version. */
	public String skippedVersion = "";
	/** With pinning on, the board minimizes to the pinned view by itself after each of your moves. */
	public boolean autoMinimize = true;
	/** Where the pinned view sits: 0 top left, 1 top right, 2 bottom left, 3 bottom right. */
	public int pinCorner = 1;
	/** Pinned view size: 0 small, 1 medium, 2 large. */
	public int pinSize = 1;
	/** Tweakeroo's periodic/hold attack and use keep running while a game screen is open (needs Tweakeroo). */
	public boolean tweakerooCompat = false;
	/** "James Mode": upside-down camera only (controls are untouched). Applied live, never written to vanilla options. */
	public boolean jamesMode = false;
	/** "James Mode but WORSE": upside-down camera plus inverted mouse and flipped movement. */
	public boolean jamesWorse = false;
	/** Updraft: best score on this computer, so it works offline. */
	public int updraftBest = 0;
	/** Updraft: finished runs on this computer. */
	public int updraftRuns = 0;
	/** Snake: best score on this computer, so it works offline. */
	public int snakeBest = 0;
	/** Snake: finished runs on this computer. */
	public int snakeRuns = 0;
	/** Colorburst: +2 and +4 can be stacked in games I host (picked in the lobby). */
	public boolean colorburstStacking = false;
	/** Seconds played with either James Mode on, on this computer (shown offline). */
	public long jamesSeconds = 0;
	/** James Mode seconds the relay hasn't been sent yet (offline play, or more than it takes at once). */
	public long jamesUnsent = 0;
	/** Chat: relay chat messages also appear in Minecraft's chat, as "[Minigames] Name: text". */
	public boolean chatInMinecraft = false;
	/** Chat: a pop-up and a sound when a message arrives while the Chat tab isn't open. */
	public boolean chatNotifications = true;
	/** Chat: GIFs animate (off shows their first frame). */
	public boolean playGifs = true;
	/** Board picked in the Scoreboard tab's Leaderboard dropdown, such as wins_all or james_time. */
	public String leaderboard = "wins_all";

	/** True while the world should be upside down (either James Mode; safe to call before the config has loaded). */
	public static boolean james() {
		MinigamesConfig cfg = dev.minigames.MinigamesClient.config();
		return cfg != null && (cfg.jamesMode || cfg.jamesWorse);
	}

	/**
	 * True while plain James Mode is on: mouse look is flipped so it feels normal on the upside-down
	 * screen. James Mode but WORSE leaves the mouse raw, which feels inverted.
	 */
	public static boolean jamesMouseFix() {
		MinigamesConfig cfg = dev.minigames.MinigamesClient.config();
		return cfg != null && cfg.jamesMode && !cfg.jamesWorse;
	}

	/** True while movement keys should be swapped (James Mode but WORSE only). */
	public static boolean jamesControls() {
		MinigamesConfig cfg = dev.minigames.MinigamesClient.config();
		return cfg != null && cfg.jamesWorse;
	}

	public static MinigamesConfig load() {
		try {
			if (Files.exists(FILE)) {
				MinigamesConfig cfg = GSON.fromJson(Files.readString(FILE, StandardCharsets.UTF_8), MinigamesConfig.class);
				if (cfg != null) {
					if (cfg.key == null) cfg.key = "";
					if (cfg.leaderboard == null) cfg.leaderboard = "wins_all";
					cfg.jamesSeconds = Math.max(0, cfg.jamesSeconds);
					cfg.jamesUnsent = Math.max(0, Math.min(cfg.jamesUnsent, cfg.jamesSeconds));
					if (cfg.relay == null || cfg.relay.isBlank()) {
						cfg.relay = DEFAULT_RELAY;
						cfg.save();
					}
					return cfg;
				}
			}
		} catch (Exception e) {
			MinigamesClient.LOGGER.warn("Could not read {}, using defaults", FILE, e);
		}
		MinigamesConfig cfg = new MinigamesConfig();
		cfg.save();
		return cfg;
	}

	public void save() {
		try {
			Files.createDirectories(FILE.getParent());
			Files.writeString(FILE, GSON.toJson(this), StandardCharsets.UTF_8);
		} catch (IOException e) {
			MinigamesClient.LOGGER.warn("Could not save {}", FILE, e);
		}
	}

	public boolean isConfigured() {
		return !relay.isBlank();
	}

	/** The relay address without a pasted scheme (ws://, tcp://, http://...), path or trailing slash. */
	private String cleanRelay() {
		String r = relay.trim();
		int scheme = r.indexOf("://");
		if (scheme >= 0) r = r.substring(scheme + 3);
		int slash = r.indexOf('/');
		if (slash >= 0) r = r.substring(0, slash);
		return r.trim();
	}

	public String host() {
		String r = cleanRelay();
		int colon = r.lastIndexOf(':');
		return colon > 0 ? r.substring(0, colon) : r;
	}

	public int port() {
		String r = cleanRelay();
		int colon = r.lastIndexOf(':');
		if (colon > 0) {
			try {
				return Integer.parseInt(r.substring(colon + 1).trim());
			} catch (NumberFormatException ignored) {
			}
		}
		return 25590;
	}
}
