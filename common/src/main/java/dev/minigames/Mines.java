package dev.minigames;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import dev.minigames.net.RelayConnection;

/**
 * Mines, a casino game run by the relay: bet chips, pick how many mines hide in a 5x5 grid, then uncover
 * tiles. Each safe tile raises the payout; a mine loses the bet. The relay places the mines and only tells
 * us where they were once the game is over, so nothing on this side can peek. Game thread only.
 */
public final class Mines {
	public static final int TILES = 25, SIZE = 5;

	public enum State { NONE, PLAYING, LOST, CASHED }

	private String id = "";
	private State state = State.NONE;
	private int bet, count, payout;
	private double mult = 1, next;
	private final List<Integer> picked = new ArrayList<>();
	private final Set<Integer> mines = new HashSet<>();
	private int hit = -1;
	/** The tile we asked about and are waiting on (-1: none), and when we asked. */
	private int pendingTile = -1;
	private boolean pendingStart, pendingCash;
	private long pendingAt;
	/** When the game last changed state (for the screen's animations). */
	private long changedAt;

	private static boolean online() {
		return MinigamesClient.connection().status() == RelayConnection.Status.ONLINE;
	}

	// ----- state for the screen -----

	public State state() {
		return state;
	}

	public boolean playing() {
		return state == State.PLAYING;
	}

	public int bet() {
		return bet;
	}

	public int count() {
		return count;
	}

	public int payout() {
		return payout;
	}

	/** The multiplier for the tiles uncovered so far (1 before the first). */
	public double mult() {
		return mult;
	}

	/** The multiplier after one more safe tile (0 when every safe tile is uncovered). */
	public double next() {
		return next;
	}

	public List<Integer> picked() {
		return Collections.unmodifiableList(picked);
	}

	/** Where the mines were (only once the game is over). */
	public Set<Integer> mines() {
		return Collections.unmodifiableSet(mines);
	}

	public int hit() {
		return hit;
	}

	public int pendingTile() {
		return busy() ? pendingTile : -1;
	}

	/** True while waiting for the relay's answer (gives up after a few seconds). */
	public boolean busy() {
		return (pendingTile >= 0 || pendingStart || pendingCash) && online() && MinigamesClient.now() - pendingAt < 5000;
	}

	public long changedAt() {
		return changedAt;
	}

	/** What cashing out now would pay. */
	public int cashValue() {
		return (int) Math.floor(bet * mult + 1e-9);
	}

	/** The multiplier for the first tile with this many mines, worked out like the relay does. */
	public static double firstMult(int mines) {
		double m = 1.02 * TILES / (TILES - mines);
		return Math.floor(m * 100 + 1e-9) / 100;
	}

	// ----- actions -----

	public void start(int betAmount, int mineCount) {
		if (!online() || busy() || state == State.PLAYING) return;
		JsonObject m = new JsonObject();
		m.addProperty("t", "mines_start");
		m.addProperty("bet", betAmount);
		m.addProperty("count", mineCount);
		MinigamesClient.connection().send(m);
		pendingStart = true;
		pendingAt = MinigamesClient.now();
	}

	public void pick(int tile) {
		if (!online() || busy() || state != State.PLAYING || picked.contains(tile)) return;
		JsonObject m = new JsonObject();
		m.addProperty("t", "mines_pick");
		m.addProperty("id", id);
		m.addProperty("tile", tile);
		MinigamesClient.connection().send(m);
		pendingTile = tile;
		pendingAt = MinigamesClient.now();
	}

	public void cashOut() {
		if (!online() || busy() || state != State.PLAYING || picked.isEmpty()) return;
		JsonObject m = new JsonObject();
		m.addProperty("t", "mines_cash");
		m.addProperty("id", id);
		MinigamesClient.connection().send(m);
		pendingCash = true;
		pendingAt = MinigamesClient.now();
	}

	/** Back to the bet picker after a finished game. */
	public void clear() {
		if (state != State.PLAYING) state = State.NONE;
	}

	// ----- relay events -----

	void onConnected() {
		clearPending();
		JsonObject m = new JsonObject();
		m.addProperty("t", "mines_resume");
		MinigamesClient.connection().send(m);
	}

	void onDisconnected() {
		clearPending();
	}

	/** A relay error ends whatever we were waiting for. */
	void onError() {
		clearPending();
	}

	private void clearPending() {
		pendingTile = -1;
		pendingStart = pendingCash = false;
	}

	void onMines(JsonObject msg) {
		State before = state;
		int pickedBefore = picked.size();
		id = str(msg, "id");
		bet = num(msg, "bet", 0);
		count = num(msg, "count", 1);
		payout = num(msg, "payout", 0);
		mult = dbl(msg, "mult", 1);
		next = dbl(msg, "next", 0);
		picked.clear();
		if (msg.has("picked") && msg.get("picked").isJsonArray()) {
			for (JsonElement e : msg.getAsJsonArray("picked")) {
				try {
					picked.add(e.getAsInt());
				} catch (RuntimeException ignored) {
				}
			}
		}
		mines.clear();
		if (msg.has("mines") && msg.get("mines").isJsonArray()) {
			for (JsonElement e : msg.getAsJsonArray("mines")) {
				try {
					mines.add(e.getAsInt());
				} catch (RuntimeException ignored) {
				}
			}
		}
		hit = msg.has("hit") && !msg.get("hit").isJsonNull() ? num(msg, "hit", -1) : -1;
		state = switch (str(msg, "state")) {
			case "playing" -> State.PLAYING;
			case "lost" -> State.LOST;
			case "cashed" -> State.CASHED;
			default -> State.NONE;
		};
		clearPending();
		changedAt = MinigamesClient.now();
		// sounds: a gem, a mine or a cash out
		if (state == State.LOST && before == State.PLAYING) {
			Sounds.sting(-1);
		} else if (state == State.CASHED && before == State.PLAYING) {
			Sounds.sting(1);
		} else if (state == State.PLAYING && picked.size() > pickedBefore) {
			Sounds.game(net.minecraft.sounds.SoundEvents.EXPERIENCE_ORB_PICKUP, 1.0f + Math.min(0.9f, picked.size() * 0.06f), 0.4f);
		}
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

	private static double dbl(JsonObject o, String key, double def) {
		try {
			JsonElement e = o.get(key);
			return e == null || e.isJsonNull() ? def : e.getAsDouble();
		} catch (RuntimeException ex) {
			return def;
		}
	}
}
