package dev.minigames;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

import dev.minigames.ui.ThemePreset;

/** Settings stored in config/minigames.json. */
public final class MinigamesConfig {
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
	private static final Path FILE = dev.minigames.mc.Mc.configDir().resolve("minigames.json");

	/** The shared relay everyone connects to. */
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
	/**
	 * Lets admins send harmless pranks (James Mode for a little while, a fake pop-up, a sound). No setting
	 * for it yet (Hades wants the first prank to be a surprise); a "Let admins prank me" toggle comes later.
	 */
	public boolean allowPranks = true;
	/** The video settings Potato mode replaced (-1 = none), put back when it ends or at the next start. */
	public int potatoSavedDistance = -1, potatoSavedFps = -1;
	/** The admin key this player signed in with (empty: not an admin). Kept only on this computer. */
	public String adminKey = "";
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
	/**
	 * Chat: relay chat messages are mirrored into Minecraft's chat as "[MG] Name: text", so both chats
	 * show together. Replaces 1.17's chatInMinecraft (which was off by default); on by default.
	 */
	public boolean mirrorChat = true;
	/** The shared music player: songs other players request play for everyone with this on. */
	public boolean musicOn = true;
	/** Music volume, 0-100 (on top of Minecraft's master volume). */
	public int musicVolume = 50;
	/** A "Now playing" pop-up when a new song starts. */
	public boolean musicPopups = true;
	/** Minecraft's chat screen starts in Minigames mode (Enter sends to the relay) instead of Server mode. */
	public boolean chatStartMinigames = false;
	/** The Server | Gamblin Time pill in Minecraft's chat screen is shown (Tab still switches when it's hidden). */
	public boolean chatSwitchShown = true;
	/** Where that pill was dragged to: x from the left, y from the bottom of the screen (-1: the default spot). */
	public int chatSwitchX = -1, chatSwitchY = -1;
	/** Do Not Disturb: no pop-ups, GIF pop-ups, or invite and chat sounds. Invites still wait in the menu. */
	public boolean doNotDisturb = false;
	/** Keyboard shortcuts show their key (Space, H, ...) on the buttons they press. */
	public boolean keyHints = true;

	// ----- sounds -----
	/** Master volume for every Minigames sound, 0..100. */
	public int soundVolume = 100;
	public boolean soundClicks = true;
	public boolean soundTurn = true;
	public boolean soundChat = true;
	public boolean soundMention = true;
	public boolean soundGame = true;
	public boolean soundWinLose = true;
	public boolean soundInvite = true;

	// ----- look -----
	/** Theme preset id (midnight, abyss, forest, ember, sakura, mono, light, contrast) or "custom". */
	public String theme = "midnight";
	/** The preset Custom started from, for "Reset to preset". */
	public String customBase = "midnight";
	public String customAccent = "#7C5CFF";
	public String customBackground = "#14161B";
	public String customText = "#E9EBF1";
	/** Main panel opacity, 40..100 %. */
	public int panelOpacity = 100;
	/** Corner roundness, 0 (square) .. 12 (the original look). */
	public int cornerRadius = 12;
	/** Size of the Minigames menu panel, 90..125 %. */
	public int menuScale = 100;
	/**
	 * The experimental layout: four top tabs (Play, Casino, Chat, Music) with Settings behind a gear, Watch and
	 * Scores inside Play, the casino split into tables and quick games, a music bar on every tab, settings in
	 * sections, chips beside Back on casino games and GIFs in the pop-up corner. Off: the original layout.
	 */
	public boolean experimentalUi = false;
	/** Chat: a pop-up and a sound when a message arrives while the Chat tab isn't open. */
	public boolean chatNotifications = true;
	/** Chat: GIFs animate (off shows their first frame). */
	public boolean playGifs = true;
	/** Chat: GIFs sent to Minigames chat play for a few seconds in the top left while the Chat tab isn't open. */
	public boolean gifsOnScreen = true;
	/** Board picked in the Scoreboard tab's Leaderboard dropdown, such as wins_all or james_time. */
	public String leaderboard = "wins_all";
	/** Game ids played most recently first (the Play tab's "Recently played" row), at most 3. */
	public java.util.List<String> recentGames = new java.util.ArrayList<>();

	/** Puts a game at the front of the recently played list and saves. */
	public void notePlayed(String gameId) {
		if (gameId == null || gameId.isEmpty()) return;
		if (recentGames == null) recentGames = new java.util.ArrayList<>();
		if (!recentGames.isEmpty() && recentGames.get(0).equals(gameId)) return;
		recentGames.remove(gameId);
		recentGames.add(0, gameId);
		while (recentGames.size() > 3) recentGames.remove(recentGames.size() - 1);
		save();
	}

	// ----- admin pranks: James Mode for a while, never saved -----
	private static long prankJamesUntil, prankWorseUntil;

	public static boolean prankJames() {
		return dev.minigames.MinigamesClient.now() < prankJamesUntil;
	}

	public static boolean prankWorse() {
		return dev.minigames.MinigamesClient.now() < prankWorseUntil;
	}

	public static void startPrank(boolean worse, long ms) {
		long until = dev.minigames.MinigamesClient.now() + ms;
		if (worse) {
			prankWorseUntil = until;
			prankJamesUntil = 0;
		} else {
			prankJamesUntil = until;
			prankWorseUntil = 0;
		}
	}

	/** Ends a running James prank. Returns true if one was running. */
	public static boolean endPrank() {
		boolean was = prankJames() || prankWorse();
		prankJamesUntil = prankWorseUntil = 0;
		return was;
	}

	/** True while the world should be upside down (either James Mode; safe to call before the config has loaded). */
	public static boolean james() {
		MinigamesConfig cfg = dev.minigames.MinigamesClient.config();
		return cfg != null && (cfg.jamesMode || cfg.jamesWorse || prankJames() || prankWorse());
	}

	/**
	 * True while plain James Mode is on: mouse look is flipped so it feels normal on the upside-down
	 * screen. James Mode but WORSE leaves the mouse raw, which feels inverted.
	 */
	public static boolean jamesMouseFix() {
		MinigamesConfig cfg = dev.minigames.MinigamesClient.config();
		return cfg != null && (cfg.jamesMode || prankJames()) && !(cfg.jamesWorse || prankWorse());
	}

	/** True while movement keys should be swapped (James Mode but WORSE only). */
	public static boolean jamesControls() {
		MinigamesConfig cfg = dev.minigames.MinigamesClient.config();
		return cfg != null && (cfg.jamesWorse || prankWorse());
	}

	public static MinigamesConfig load() {
		try {
			if (Files.exists(FILE)) {
				MinigamesConfig cfg = GSON.fromJson(Files.readString(FILE, StandardCharsets.UTF_8), MinigamesConfig.class);
				if (cfg != null) {
					if (cfg.key == null) cfg.key = "";
					if (cfg.leaderboard == null) cfg.leaderboard = "wins_all";
					if (cfg.recentGames == null) cfg.recentGames = new java.util.ArrayList<>();
					cfg.jamesSeconds = Math.max(0, cfg.jamesSeconds);
					cfg.jamesUnsent = Math.max(0, Math.min(cfg.jamesUnsent, cfg.jamesSeconds));
					cfg.sanitizeLook();
					// everyone uses the built-in relay (Settings no longer has an address or key to change)
					if (!DEFAULT_RELAY.equals(cfg.relay) || !cfg.key.isEmpty()) {
						cfg.relay = DEFAULT_RELAY;
						cfg.key = "";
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

	/** Puts missing or out-of-range sound and look values back to something valid. */
	void sanitizeLook() {
		soundVolume = Math.max(0, Math.min(100, soundVolume));
		musicVolume = Math.max(0, Math.min(100, musicVolume));
		if (theme == null || theme.isBlank()) theme = "midnight";
		if (customBase == null || customBase.isBlank()) customBase = "midnight";
		ThemePreset base = ThemePreset.byId(customBase);
		if (ThemePreset.parseHex(customAccent) == null) customAccent = ThemePreset.toHex(base.accent());
		if (ThemePreset.parseHex(customBackground) == null) customBackground = ThemePreset.toHex(base.panel());
		if (ThemePreset.parseHex(customText) == null) customText = ThemePreset.toHex(base.text());
		panelOpacity = Math.max(40, Math.min(100, panelOpacity == 0 ? 100 : panelOpacity));
		cornerRadius = Math.max(0, Math.min(12, cornerRadius));
		menuScale = Math.max(90, Math.min(125, menuScale == 0 ? 100 : menuScale));
	}

	/** The colors to use: a preset, or the Custom colors built into a full theme. */
	public ThemePreset themePreset() {
		if (!ThemePreset.CUSTOM.equalsIgnoreCase(theme)) return ThemePreset.byId(theme);
		return customPreset();
	}

	/** The Custom colors as a full theme (also shown on the Custom swatch while another theme is active). */
	public ThemePreset customPreset() {
		ThemePreset base = ThemePreset.byId(customBase);
		Integer a = ThemePreset.parseHex(customAccent), b = ThemePreset.parseHex(customBackground), t = ThemePreset.parseHex(customText);
		return ThemePreset.derive(ThemePreset.CUSTOM, "Custom", a != null ? a : base.accent(), b != null ? b : base.panel(),
				t != null ? t : base.text());
	}

	/** Custom colors, opacity and corners back to a preset's own. */
	public void resetCustomTo(ThemePreset p) {
		customBase = p.id();
		customAccent = ThemePreset.toHex(p.accent());
		customBackground = ThemePreset.toHex(p.panel());
		customText = ThemePreset.toHex(p.text());
		panelOpacity = 100;
		cornerRadius = 12;
		menuScale = 100;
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
