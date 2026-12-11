package dev.minigames;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import dev.minigames.net.RelayConnection;

/**
 * Slots, a casino game run by the relay: three reels on one strip, three rows showing and five lines (the
 * rows and both diagonals). The relay picks the reel stops, pays out and keeps a jackpot shared by everyone
 * (1% of every bet goes into it; three crowns on a line wins it). Game thread only.
 */
public final class Slots {
	/** The relay's reel strip: 0 berry, 1 bell, 2 coin, 3 gem, 4 star, 5 crown. */
	public static final int[] REEL = {4, 2, 3, 0, 1, 5, 0, 1, 2, 0, 3, 4, 1, 2, 0, 0, 2, 1, 3, 4, 0, 2, 1, 0};
	public static final int[][] LINES = {{1, 1, 1}, {0, 0, 0}, {2, 2, 2}, {0, 1, 2}, {2, 1, 0}};
	/** Three in a line, times the line bet (bet / 5), per symbol; crowns win the jackpot. */
	public static final int[] PAY3 = {10, 16, 25, 50, 90};
	public static final int PAY2_BERRY = 2;
	public static final String[] NAMES = {"Berry", "Bell", "Coin", "Gem", "Star", "Crown"};
	public static final int CROWN = 5;

	public record Line(int line, int symbol, int count, int pay, boolean jackpot) {
	}

	/** One spin as the relay sent it, and when it arrived (the screen spins the reels from then). */
	public record Spin(int bet, int[] stops, List<Line> lines, int payout, int jackpotWon, long at) {
	}

	private Spin last;
	private int jackpot = -1;
	private boolean waiting;
	private long waitingSince;

	private static boolean online() {
		return MinigamesClient.connection().status() == RelayConnection.Status.ONLINE;
	}

	public Spin last() {
		return last;
	}

	/** The shared jackpot as the relay last said (-1: not known yet). */
	public int jackpot() {
		return jackpot;
	}

	public boolean waiting() {
		if (waiting && MinigamesClient.now() - waitingSince > 4000) waiting = false;
		return waiting && online();
	}

	public void requestInfo() {
		if (!online()) return;
		JsonObject m = new JsonObject();
		m.addProperty("t", "slots_info");
		MinigamesClient.connection().send(m);
	}

	public void spin(int bet) {
		if (!online() || waiting()) return;
		JsonObject m = new JsonObject();
		m.addProperty("t", "slots_spin");
		m.addProperty("bet", bet);
		MinigamesClient.connection().send(m);
		waiting = true;
		waitingSince = MinigamesClient.now();
	}

	void onDisconnected() {
		waiting = false;
	}

	void onError() {
		waiting = false;
	}

	void onInfo(JsonObject msg) {
		jackpot = num(msg, "jackpot", jackpot);
	}

	/** A spin from the relay (also used by the CI screenshot check). */
	public void onSpin(JsonObject msg) {
		waiting = false;
		int[] stops = new int[3];
		try {
			int i = 0;
			for (JsonElement e : msg.getAsJsonArray("stops")) {
				if (i < 3) stops[i++] = Math.floorMod(e.getAsInt(), REEL.length);
			}
		} catch (RuntimeException e) {
			return;
		}
		List<Line> lines = new ArrayList<>();
		if (msg.has("lines") && msg.get("lines").isJsonArray()) {
			for (JsonElement e : msg.getAsJsonArray("lines")) {
				if (!e.isJsonObject()) continue;
				JsonObject o = e.getAsJsonObject();
				int line = num(o, "line", -1);
				if (line < 0 || line >= LINES.length) continue;
				lines.add(new Line(line, num(o, "symbol", 0), num(o, "count", 3), num(o, "pay", 0),
						o.has("jackpot") && o.get("jackpot").getAsBoolean()));
			}
		}
		jackpot = num(msg, "jackpot", jackpot);
		last = new Spin(num(msg, "bet", 0), stops, Collections.unmodifiableList(lines), num(msg, "payout", 0),
				num(msg, "jackpotWon", 0), MinigamesClient.now());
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
