package dev.minigames;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import dev.minigames.net.RelayConnection;

/**
 * Hi-Lo, a casino game run by the relay: bet, see a card, and guess whether the next one is higher or the
 * same, or lower or the same (aces high). Each right guess multiplies the fair odds by 1 / the chance of
 * it, and the payout is those odds plus 2%; a wrong one loses the bet. Skip swaps the card without changing anything. Cards are 0..51 with rank
 * card % 13 (0 = two .. 12 = ace), like Hold'em on the relay. Game thread only.
 */
public final class HiLo {
	public enum State { NONE, PLAYING, LOST, CASHED }

	private String id = "";
	private State state = State.NONE;
	private int bet, payout, wins;
	private double mult = 1, hi, lo;
	private final List<Integer> cards = new ArrayList<>();
	private boolean pending;
	private long pendingAt, changedAt;

	private static boolean online() {
		return MinigamesClient.connection().status() == RelayConnection.Status.ONLINE;
	}

	public static int rank(int card) {
		return card % 13;
	}

	public State state() {
		return state;
	}

	public boolean playing() {
		return state == State.PLAYING;
	}

	public int bet() {
		return bet;
	}

	public int payout() {
		return payout;
	}

	public int wins() {
		return wins;
	}

	public double mult() {
		return mult;
	}

	/** The multiplier after a right "higher or same" guess (0: that guess always wins, so it isn't offered). */
	public double hi() {
		return hi;
	}

	public double lo() {
		return lo;
	}

	public List<Integer> cards() {
		return Collections.unmodifiableList(cards);
	}

	/** The card showing now, or -1. */
	public int card() {
		return cards.isEmpty() ? -1 : cards.get(cards.size() - 1);
	}

	public long changedAt() {
		return changedAt;
	}

	public boolean busy() {
		return pending && online() && MinigamesClient.now() - pendingAt < 5000;
	}

	public int cashValue() {
		return (int) Math.floor(bet * mult + 1e-9);
	}

	private void send(JsonObject m) {
		MinigamesClient.connection().send(m);
		pending = true;
		pendingAt = MinigamesClient.now();
	}

	public void start(int amount) {
		if (!online() || busy() || state == State.PLAYING) return;
		JsonObject m = new JsonObject();
		m.addProperty("t", "hilo_start");
		m.addProperty("bet", amount);
		send(m);
	}

	/** "hi", "lo" or "skip". */
	public void guess(String guess) {
		if (!online() || busy() || state != State.PLAYING) return;
		if ("hi".equals(guess) && hi <= 0 || "lo".equals(guess) && lo <= 0) return;
		JsonObject m = new JsonObject();
		m.addProperty("t", "hilo_guess");
		m.addProperty("id", id);
		m.addProperty("guess", guess);
		send(m);
	}

	public void cashOut() {
		if (!online() || busy() || state != State.PLAYING || wins == 0) return;
		JsonObject m = new JsonObject();
		m.addProperty("t", "hilo_cash");
		m.addProperty("id", id);
		send(m);
	}

	void onConnected() {
		pending = false;
		JsonObject m = new JsonObject();
		m.addProperty("t", "hilo_resume");
		MinigamesClient.connection().send(m);
	}

	void onDisconnected() {
		pending = false;
	}

	void onError() {
		pending = false;
	}

	/** The game from the relay (also used by the CI screenshot check). */
	public void onHilo(JsonObject msg) {
		State before = state;
		int winsBefore = wins, countBefore = cards.size();
		id = str(msg, "id");
		bet = num(msg, "bet", 0);
		payout = num(msg, "payout", 0);
		wins = num(msg, "wins", 0);
		mult = dbl(msg, "mult", 1);
		hi = dbl(msg, "hi", 0);
		lo = dbl(msg, "lo", 0);
		cards.clear();
		if (msg.has("cards") && msg.get("cards").isJsonArray()) {
			for (JsonElement e : msg.getAsJsonArray("cards")) {
				try {
					cards.add(Math.floorMod(e.getAsInt(), 52));
				} catch (RuntimeException ignored) {
				}
			}
		}
		state = switch (str(msg, "state")) {
			case "playing" -> State.PLAYING;
			case "lost" -> State.LOST;
			case "cashed" -> State.CASHED;
			default -> State.NONE;
		};
		pending = false;
		changedAt = MinigamesClient.now();
		if (state == State.LOST && before == State.PLAYING) {
			Sounds.sting(-1);
		} else if (state == State.CASHED && before == State.PLAYING) {
			Sounds.sting(1);
		} else if (state == State.PLAYING && wins > winsBefore) {
			Sounds.game(net.minecraft.sounds.SoundEvents.EXPERIENCE_ORB_PICKUP, 1.0f + Math.min(0.9f, wins * 0.08f), 0.4f);
		} else if (cards.size() != countBefore) {
			Sounds.game(net.minecraft.sounds.SoundEvents.UI_BUTTON_CLICK.value(), 1.5f, 0.25f);
		}
	}

	/** Back to the bet picker after a finished game. */
	public void clear() {
		if (state != State.PLAYING) state = State.NONE;
	}

	static String str(JsonObject o, String key) {
		JsonElement e = o.get(key);
		try {
			return e == null || e.isJsonNull() ? "" : e.getAsString();
		} catch (RuntimeException ex) {
			return "";
		}
	}

	static int num(JsonObject o, String key, int def) {
		try {
			JsonElement e = o.get(key);
			return e == null || e.isJsonNull() ? def : e.getAsInt();
		} catch (RuntimeException ex) {
			return def;
		}
	}

	static double dbl(JsonObject o, String key, double def) {
		try {
			JsonElement e = o.get(key);
			return e == null || e.isJsonNull() ? def : e.getAsDouble();
		} catch (RuntimeException ex) {
			return def;
		}
	}
}
