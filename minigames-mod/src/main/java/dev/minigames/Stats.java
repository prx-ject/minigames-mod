package dev.minigames;

import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;

import net.fabricmc.loader.api.FabricLoader;

/** All-time win/loss/draw record per opponent, stored in config/minigames_stats.json. */
public final class Stats {
	public enum Result { WIN, LOSS, DRAW }

	/** Wins, losses and draws for one game type. */
	public static final class Record {
		public int wins, losses, draws;

		void add(Result r) {
			switch (r) {
				case WIN -> wins++;
				case LOSS -> losses++;
				case DRAW -> draws++;
			}
		}
	}

	/** Everything recorded against one opponent. */
	public static final class Opponent {
		/** Name as last seen, with its original capitalisation. */
		public String name = "";
		public int wins, losses, draws;
		public long lastPlayed;
		/** Per game id, so later games can be shown separately. */
		public Map<String, Record> games = new LinkedHashMap<>();

		public int total() {
			return wins + losses + draws;
		}

		/** Wins as a fraction of all games, 0 when none were played. */
		public float winRate() {
			int t = total();
			return t == 0 ? 0 : wins / (float) t;
		}
	}

	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
	private static final Path FILE = FabricLoader.getInstance().getConfigDir().resolve("minigames_stats.json");
	private static final Type MAP_TYPE = new TypeToken<LinkedHashMap<String, Opponent>>() {
	}.getType();

	private static Map<String, Opponent> byName = new LinkedHashMap<>();

	private Stats() {
	}

	public static void load() {
		try {
			if (Files.exists(FILE)) {
				Map<String, Opponent> loaded = GSON.fromJson(Files.readString(FILE, StandardCharsets.UTF_8), MAP_TYPE);
				if (loaded != null) {
					loaded.values().removeIf(o -> o == null);
					for (Opponent o : loaded.values()) {
						if (o.name == null) o.name = "";
						if (o.games == null) o.games = new LinkedHashMap<>();
					}
					byName = loaded;
				}
			}
		} catch (Exception e) {
			MinigamesClient.LOGGER.warn("Could not read {}, starting a fresh scoreboard", FILE, e);
		}
	}

	private static void save() {
		try {
			Files.createDirectories(FILE.getParent());
			Files.writeString(FILE, GSON.toJson(byName, MAP_TYPE), StandardCharsets.UTF_8);
		} catch (Exception e) {
			MinigamesClient.LOGGER.warn("Could not save {}", FILE, e);
		}
	}

	/** Records one finished round against an opponent and saves right away. */
	public static void record(String opponent, String gameId, Result result) {
		if (opponent == null || opponent.isBlank()) return;
		Opponent o = byName.computeIfAbsent(opponent.toLowerCase(Locale.ROOT), k -> new Opponent());
		o.name = opponent;
		switch (result) {
			case WIN -> o.wins++;
			case LOSS -> o.losses++;
			case DRAW -> o.draws++;
		}
		o.lastPlayed = System.currentTimeMillis();
		o.games.computeIfAbsent(gameId, k -> new Record()).add(result);
		save();
		MinigamesClient.LOGGER.info("Minigames: recorded {} vs {} ({})", result, opponent, gameId);
	}

	/** Opponents sorted by most games played, then most recent. */
	public static List<Opponent> opponents() {
		List<Opponent> list = new ArrayList<>(byName.values());
		list.sort(Comparator.comparingInt(Opponent::total).reversed()
				.thenComparing(Comparator.comparingLong((Opponent o) -> o.lastPlayed).reversed()));
		return list;
	}

	/** Totals across every opponent. */
	public static Opponent overall() {
		Opponent sum = new Opponent();
		for (Opponent o : byName.values()) {
			sum.wins += o.wins;
			sum.losses += o.losses;
			sum.draws += o.draws;
			sum.lastPlayed = Math.max(sum.lastPlayed, o.lastPlayed);
		}
		return sum;
	}

	/** Short relative time such as "5m ago" or "2d ago". */
	public static String ago(long epochMs) {
		if (epochMs <= 0) return "";
		long s = Math.max(0, (System.currentTimeMillis() - epochMs) / 1000);
		if (s < 60) return "just now";
		if (s < 3600) return (s / 60) + "m ago";
		if (s < 86400) return (s / 3600) + "h ago";
		if (s < 86400L * 30) return (s / 86400) + "d ago";
		if (s < 86400L * 365) return (s / (86400L * 30)) + "mo ago";
		return (s / (86400L * 365)) + "y ago";
	}
}
