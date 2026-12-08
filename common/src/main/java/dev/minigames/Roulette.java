package dev.minigames;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import dev.minigames.net.RelayConnection;

/**
 * Roulette, a casino game run by the relay: one single-zero table shared by everyone who has it open.
 * Bets go in during a betting window, then the relay spins once for the whole table and pays everyone
 * from their chip wallet. We only keep the table as the relay last sent it. Game thread only.
 */
public final class Roulette {
	public enum Phase { IDLE, BETTING, SPIN }

	public record Bet(String name, String kind, int value, int amount) {
	}

	public record Payout(String name, int payout, int bet) {
	}

	/** The wheel's numbers in order (single zero). */
	public static final int[] WHEEL = {0, 32, 15, 19, 4, 21, 2, 25, 17, 34, 6, 27, 13, 36, 11, 30, 8, 23, 10, 5, 24, 16, 33, 1, 20,
			14, 31, 9, 22, 18, 29, 7, 28, 12, 35, 3, 26};
	private static final int[] RED = {1, 3, 5, 7, 9, 12, 14, 16, 18, 19, 21, 23, 25, 27, 30, 32, 34, 36};

	private boolean joined;
	private int round;
	private Phase phase = Phase.IDLE;
	private long endsAt, spinAt;
	private final List<Bet> bets = new ArrayList<>();
	private final List<String> players = new ArrayList<>();
	private final List<Integer> last = new ArrayList<>();
	private final List<Payout> payouts = new ArrayList<>();
	private int number = -1;

	public static boolean isRed(int n) {
		for (int r : RED) if (r == n) return true;
		return false;
	}

	private static boolean online() {
		return MinigamesClient.connection().status() == RelayConnection.Status.ONLINE;
	}

	// ----- state -----

	public Phase phase() {
		return phase;
	}

	public int round() {
		return round;
	}

	/** Ms left in the betting window or the spin. */
	public long left() {
		return Math.max(0, endsAt - MinigamesClient.now());
	}

	/** When the current spin's result arrived (the strip spins from then). */
	public long spinAt() {
		return spinAt;
	}

	public int number() {
		return number;
	}

	public List<Bet> bets() {
		return Collections.unmodifiableList(bets);
	}

	public List<String> players() {
		return Collections.unmodifiableList(players);
	}

	/** Recent numbers, newest first. */
	public List<Integer> last() {
		return Collections.unmodifiableList(last);
	}

	public List<Payout> payouts() {
		return Collections.unmodifiableList(payouts);
	}

	/** My bets on this spin, added up. */
	public int myTotal() {
		int n = 0;
		for (Bet b : bets) if (b.name().equalsIgnoreCase(MinigamesState.myName())) n += b.amount();
		return n;
	}

	// ----- actions -----

	public void join() {
		joined = true;
		send("roulette_join");
	}

	public void leave() {
		joined = false;
		send("roulette_leave");
	}

	public void bet(String kind, int value, int amount) {
		if (!online() || phase != Phase.BETTING) return;
		JsonObject m = new JsonObject();
		m.addProperty("t", "roulette_bet");
		m.addProperty("round", round);
		m.addProperty("kind", kind);
		if (kind.equals("number") || kind.equals("dozen") || kind.equals("column")) m.addProperty("value", value);
		m.addProperty("amount", amount);
		MinigamesClient.connection().send(m);
	}

	public void clear() {
		send("roulette_clear");
	}

	private static void send(String type) {
		if (!online()) return;
		JsonObject m = new JsonObject();
		m.addProperty("t", type);
		MinigamesClient.connection().send(m);
	}

	// ----- relay events -----

	void onConnected() {
		phase = Phase.IDLE;
		if (joined) send("roulette_join"); // back at the table after a reconnect
	}

	void onDisconnected() {
		phase = Phase.IDLE;
	}

	/** The table from the relay (also used by the CI screenshot check). */
	public void onRoulette(JsonObject msg) {
		Phase before = phase;
		int roundBefore = round;
		round = num(msg, "round", round);
		phase = switch (str(msg, "phase")) {
			case "betting" -> Phase.BETTING;
			case "spin" -> Phase.SPIN;
			default -> Phase.IDLE;
		};
		endsAt = MinigamesClient.now() + num(msg, "left", 0);
		if (phase == Phase.SPIN && (before != Phase.SPIN || round != roundBefore)) spinAt = MinigamesClient.now();
		number = phase == Phase.SPIN ? num(msg, "number", -1) : -1;
		bets.clear();
		for (JsonObject o : objects(msg, "bets")) {
			bets.add(new Bet(str(o, "name"), str(o, "kind"), num(o, "value", -1), num(o, "amount", 0)));
		}
		players.clear();
		if (msg.has("players") && msg.get("players").isJsonArray()) {
			for (JsonElement e : msg.getAsJsonArray("players")) players.add(e.getAsString());
		}
		last.clear();
		if (msg.has("last") && msg.get("last").isJsonArray()) {
			for (JsonElement e : msg.getAsJsonArray("last")) last.add(e.getAsInt());
		}
		payouts.clear();
		for (JsonObject o : objects(msg, "payouts")) payouts.add(new Payout(str(o, "name"), num(o, "payout", 0), num(o, "bet", 0)));
	}

	private static List<JsonObject> objects(JsonObject msg, String key) {
		List<JsonObject> out = new ArrayList<>();
		if (msg.has(key) && msg.get(key).isJsonArray()) {
			for (JsonElement e : msg.getAsJsonArray(key)) if (e.isJsonObject()) out.add(e.getAsJsonObject());
		}
		return out;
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
}
