package dev.minigames;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import dev.minigames.net.RelayConnection;

/**
 * Profile cards: what the relay knows about a player (chips, wins per game, best scores, most-played
 * game), asked for with {t:'profile'} when a card opens. An older relay never answers. Game thread only.
 */
public final class Profiles {
	public static final long TIMEOUT_MS = 3000;

	public record Profile(String name, boolean known, boolean online, String playing, int chips, int chipsRank,
			Map<String, Integer> wins, int totalWins, Map<String, Integer> bests, Map<String, Integer> plays,
			String favourite, int jamesTime, long receivedAt, int color, String title) {
	}

	private final Map<String, Profile> byName = new HashMap<>();
	private final Map<String, Long> askedAt = new HashMap<>();

	/** Asks the relay again unless a fresh answer (or question) is already there. */
	public void request(String name) {
		String key = name.toLowerCase();
		long now = MinigamesClient.now();
		Profile p = byName.get(key);
		if (p != null && now - p.receivedAt() < 5000) return;
		Long asked = askedAt.get(key);
		if (asked != null && now - asked < 2000) return;
		if (MinigamesClient.connection().status() != RelayConnection.Status.ONLINE) return;
		askedAt.put(key, now);
		JsonObject m = new JsonObject();
		m.addProperty("t", "profile");
		m.addProperty("name", name);
		MinigamesClient.connection().send(m);
	}

	public Profile get(String name) {
		return byName.get(name.toLowerCase());
	}

	/** Asked a while ago and still no answer: the relay is too old for profiles. */
	public boolean timedOut(String name) {
		Long asked = askedAt.get(name.toLowerCase());
		return get(name) == null && asked != null && MinigamesClient.now() - asked > TIMEOUT_MS;
	}

	/** An answer from the relay (also used by the CI screenshot check). */
	public void onProfile(JsonObject msg) {
		try {
			String name = msg.get("name").getAsString();
			Profile p = new Profile(name, bool(msg, "known"), bool(msg, "online"), str(msg, "playing"), num(msg, "chips", -1),
					num(msg, "chipsRank", 0), counts(msg, "wins"), num(msg, "totalWins", 0), counts(msg, "bests"), counts(msg, "plays"),
					str(msg, "favourite"), num(msg, "jamesTime", 0), MinigamesClient.now(),
					msg.has("color") ? Math.max(-1, num(msg, "color", -2)) : -2, str(msg, "title"));
			byName.put(name.toLowerCase(), p);
		} catch (RuntimeException ignored) {
		}
	}

	/** Entries of a count map, biggest first. */
	public static List<Map.Entry<String, Integer>> sorted(Map<String, Integer> m) {
		List<Map.Entry<String, Integer>> out = new ArrayList<>(m.entrySet());
		out.sort((a, b) -> b.getValue() - a.getValue());
		return out;
	}

	private static Map<String, Integer> counts(JsonObject o, String key) {
		Map<String, Integer> out = new LinkedHashMap<>();
		if (o.has(key) && o.get(key).isJsonObject()) {
			for (Map.Entry<String, JsonElement> e : o.getAsJsonObject(key).entrySet()) {
				try {
					out.put(e.getKey(), e.getValue().getAsInt());
				} catch (RuntimeException ignored) {
				}
			}
		}
		return out;
	}

	private static int num(JsonObject o, String key, int def) {
		try {
			return o.has(key) && !o.get(key).isJsonNull() ? o.get(key).getAsInt() : def;
		} catch (RuntimeException e) {
			return def;
		}
	}

	private static boolean bool(JsonObject o, String key) {
		try {
			return o.has(key) && !o.get(key).isJsonNull() && o.get(key).getAsBoolean();
		} catch (RuntimeException e) {
			return false;
		}
	}

	private static String str(JsonObject o, String key) {
		try {
			return o.has(key) && !o.get(key).isJsonNull() ? o.get(key).getAsString() : "";
		} catch (RuntimeException e) {
			return "";
		}
	}
}
