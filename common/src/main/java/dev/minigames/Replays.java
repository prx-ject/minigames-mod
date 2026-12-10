package dev.minigames;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import dev.minigames.game.Games;
import dev.minigames.game.MiniGame;

/**
 * The last finished game of each replayable game (Chess, Connect 4), kept move by move so it can be
 * watched again. Saved in config/minigames_replays.json; each player keeps their own.
 */
public final class Replays {
	/** One game message, as it was sent: {@code from} is the player who sent it. */
	public record Entry(String from, JsonObject data) {
	}

	/**
	 * One saved game, from my side.
	 *
	 * @param iStart whether I made the first move of that game
	 * @param result win, loss or draw (for me)
	 * @param vsAi   true for a game against the computer
	 */
	public record Replay(String game, String me, String opponent, boolean iStart, List<Entry> entries, long savedAt, String result, boolean vsAi) {
		public Replay {
			entries = List.copyOf(entries);
		}

		public MiniGame miniGame() {
			return Games.byId(game);
		}
	}

	private static final Gson GSON = new GsonBuilder().create();
	private static final Path FILE = dev.minigames.mc.Mc.configDir().resolve("minigames_replays.json");
	private static final Map<String, Replay> LAST = new LinkedHashMap<>();
	private static boolean loaded;

	private Replays() {
	}

	/** The saved replays, newest first. */
	public static List<Replay> all() {
		load();
		List<Replay> out = new ArrayList<>(LAST.values());
		out.sort(Comparator.comparingLong(Replay::savedAt).reversed());
		return out;
	}

	public static Replay get(String game) {
		load();
		return LAST.get(game);
	}

	/** Keeps this game as the last one of its kind and saves right away. */
	public static void save(Replay r) {
		if (r == null || r.entries().isEmpty() || r.miniGame() == null) return;
		load();
		LAST.put(r.game(), r);
		write();
	}

	/** For the screenshot check: a replay that isn't written to disk. */
	public static void putForPreview(Replay r) {
		load();
		LAST.put(r.game(), r);
	}

	private static void load() {
		if (loaded) return;
		loaded = true;
		try {
			if (!Files.exists(FILE)) return;
			JsonObject root = JsonParser.parseString(Files.readString(FILE, StandardCharsets.UTF_8)).getAsJsonObject();
			for (Map.Entry<String, JsonElement> e : root.entrySet()) {
				Replay r = fromJson(e.getValue().getAsJsonObject());
				if (r != null && r.miniGame() != null) LAST.put(r.game(), r);
			}
		} catch (Exception e) {
			MinigamesClient.LOGGER.warn("Could not read {}, starting without replays", FILE, e);
		}
	}

	private static void write() {
		try {
			JsonObject root = new JsonObject();
			for (Replay r : LAST.values()) root.add(r.game(), toJson(r));
			Files.createDirectories(FILE.getParent());
			Files.writeString(FILE, GSON.toJson(root), StandardCharsets.UTF_8);
		} catch (Exception e) {
			MinigamesClient.LOGGER.warn("Could not save {}", FILE, e);
		}
	}

	private static JsonObject toJson(Replay r) {
		JsonObject o = new JsonObject();
		o.addProperty("game", r.game());
		o.addProperty("me", r.me());
		o.addProperty("opponent", r.opponent());
		o.addProperty("iStart", r.iStart());
		o.addProperty("savedAt", r.savedAt());
		o.addProperty("result", r.result());
		o.addProperty("vsAi", r.vsAi());
		JsonArray a = new JsonArray();
		for (Entry e : r.entries()) {
			JsonObject m = new JsonObject();
			m.addProperty("from", e.from());
			m.add("data", e.data());
			a.add(m);
		}
		o.add("moves", a);
		return o;
	}

	private static Replay fromJson(JsonObject o) {
		try {
			List<Entry> entries = new ArrayList<>();
			for (JsonElement el : o.getAsJsonArray("moves")) {
				JsonObject m = el.getAsJsonObject();
				entries.add(new Entry(m.get("from").getAsString(), m.getAsJsonObject("data")));
			}
			return new Replay(o.get("game").getAsString(), o.get("me").getAsString(), o.get("opponent").getAsString(),
					o.get("iStart").getAsBoolean(), entries, o.get("savedAt").getAsLong(),
					o.has("result") ? o.get("result").getAsString() : "", o.has("vsAi") && o.get("vsAi").getAsBoolean());
		} catch (RuntimeException e) {
			return null;
		}
	}
}
