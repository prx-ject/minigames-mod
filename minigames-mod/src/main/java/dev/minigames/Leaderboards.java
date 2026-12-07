package dev.minigames;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import dev.minigames.game.Games;
import dev.minigames.game.MiniGame;
import dev.minigames.net.RelayConnection;

/**
 * High score tables for solo games (Updraft), kept by the relay. The relay stores each player's
 * best; we ask for a table with {t:'leaderboard'} and send finished runs with {t:'score'}. An older
 * relay ignores both, so a request with no answer after {@link #TIMEOUT_MS} means "needs the updated
 * relay". Game thread only.
 */
public final class Leaderboards {
	public static final long TIMEOUT_MS = 3000;

	public record Entry(int rank, String name, int score, long at) {
	}

	/** A table as the relay last sent it. youRank is 0 when I have no score yet. */
	public record Board(String game, List<Entry> entries, int youRank, int youScore, int total, long receivedAt) {
	}

	/** The relay's answer to a submitted score. previous is -1 when it was my first score. */
	public record Result(boolean newBest, int previous, long receivedAt) {
	}

	public enum Status { OFFLINE, LOADING, NEEDS_RELAY, READY }

	private final Map<String, Board> boards = new HashMap<>();
	private final Map<String, Long> askedAt = new HashMap<>();
	private final Map<String, Long> submittedAt = new HashMap<>();
	private final Map<String, Result> results = new HashMap<>();
	/** Set once any leaderboard reply arrived on this connection: the relay knows the messages. */
	private boolean supported;

	private static boolean online() {
		return MinigamesClient.connection().status() == RelayConnection.Status.ONLINE;
	}

	/** Asks the relay for the table (no-op when offline). */
	public void request(String game) {
		if (!online()) return;
		askedAt.put(game, MinigamesClient.now());
		JsonObject m = new JsonObject();
		m.addProperty("t", "leaderboard");
		m.addProperty("game", game);
		MinigamesClient.connection().send(m);
	}

	/** Requests the table once per connection; call every frame from screens that show it. */
	public void ensure(String game) {
		if (online() && !askedAt.containsKey(game)) request(game);
	}

	/** Sends a finished run. Returns false when offline (nothing sent). */
	public boolean submit(String game, int score) {
		if (!online()) return false;
		long now = MinigamesClient.now();
		submittedAt.put(game, now);
		askedAt.put(game, now);
		results.remove(game);
		JsonObject m = new JsonObject();
		m.addProperty("t", "score");
		m.addProperty("game", game);
		m.addProperty("score", Math.max(0, score));
		MinigamesClient.connection().send(m);
		return true;
	}

	public Status status(String game) {
		if (!online()) return Status.OFFLINE;
		if (boards.containsKey(game)) return Status.READY;
		Long at = askedAt.get(game);
		if (at != null && !supported && MinigamesClient.now() - at > TIMEOUT_MS) return Status.NEEDS_RELAY;
		return Status.LOADING;
	}

	public Board board(String game) {
		return boards.get(game);
	}

	/** The answer to the last score sent this connection, or null while waiting (or offline). */
	public Result result(String game) {
		return results.get(game);
	}

	/** True between sending a score and the relay's answer (gives up after the timeout). */
	public boolean waitingForResult(String game) {
		Long at = submittedAt.get(game);
		return at != null && !results.containsKey(game) && online() && MinigamesClient.now() - at <= TIMEOUT_MS;
	}

	// ----- relay events -----

	void onDisconnected() {
		askedAt.clear();
		submittedAt.clear();
		results.clear();
		supported = false;
	}

	void onLeaderboard(JsonObject msg) {
		String game = str(msg, "game");
		if (game.isEmpty()) return;
		supported = true;
		List<Entry> entries = new ArrayList<>();
		if (msg.has("entries") && msg.get("entries").isJsonArray()) {
			for (JsonElement e : msg.getAsJsonArray("entries")) {
				if (!e.isJsonObject()) continue;
				JsonObject o = e.getAsJsonObject();
				entries.add(new Entry(num(o, "rank", entries.size() + 1), str(o, "name"), num(o, "score", 0), lnum(o, "at")));
			}
		}
		int youRank = 0, youScore = 0;
		if (msg.has("you") && msg.get("you").isJsonObject()) {
			JsonObject you = msg.getAsJsonObject("you");
			youRank = num(you, "rank", 0);
			youScore = num(you, "score", 0);
		}
		long now = MinigamesClient.now();
		boards.put(game, new Board(game, entries, youRank, youScore, num(msg, "total", entries.size()), now));
		if (msg.has("newBest") && submittedAt.containsKey(game)) {
			boolean newBest = false;
			try {
				newBest = msg.get("newBest").getAsBoolean();
			} catch (RuntimeException ignored) {
			}
			int previous = msg.has("previous") && !msg.get("previous").isJsonNull() ? num(msg, "previous", -1) : -1;
			results.put(game, new Result(newBest, previous, now));
		}
	}

	void onHighScore(JsonObject msg, MinigamesState state) {
		String game = str(msg, "game");
		String name = str(msg, "name");
		if (game.isEmpty() || name.isEmpty() || name.equalsIgnoreCase(MinigamesState.myName())) return;
		int score = num(msg, "score", 0), rank = num(msg, "rank", 0);
		MiniGame g = Games.byId(game);
		String gameName = g != null ? g.name() : Character.toUpperCase(game.charAt(0)) + game.substring(1);
		String place = rank > 0 ? " (#" + rank + ")" : "";
		state.notice(gameName + " high score", name + " scored " + score + place, g != null ? g.accent() : 0xFF7C5CFF);
		MinigamesClient.chat(name + " set " + article(gameName) + " " + gameName + " high score: " + score + place);
		// keep a table we're already showing up to date
		if (boards.containsKey(game)) request(game);
	}

	private static String article(String word) {
		return "AEIOUaeiou".indexOf(word.charAt(0)) >= 0 ? "an" : "a";
	}

	private static String str(JsonObject o, String key) {
		JsonElement e = o.get(key);
		try {
			return e == null || e.isJsonNull() ? "" : e.getAsString();
		} catch (RuntimeException ex) {
			return "";
		}
	}

	private static int num(JsonObject o, String key, int def) {
		try {
			JsonElement e = o.get(key);
			return e == null || e.isJsonNull() ? def : e.getAsInt();
		} catch (RuntimeException ex) {
			return def;
		}
	}

	private static long lnum(JsonObject o, String key) {
		try {
			JsonElement e = o.get(key);
			return e == null || e.isJsonNull() ? 0 : e.getAsLong();
		} catch (RuntimeException ex) {
			return 0;
		}
	}
}
