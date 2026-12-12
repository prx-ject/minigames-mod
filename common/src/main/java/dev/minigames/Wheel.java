package dev.minigames;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import dev.minigames.net.RelayConnection;

/**
 * The Prize Wheel, run by the relay: one free spin a day, and paid spins for a fixed price. The relay picks
 * the wedge and pays straight away; the screen spins the wheel onto it. One wedge ({@link #POT}) is the
 * lottery pot: it comes up 1 spin in {@link #odds()} and wins the whole pot. Game thread only.
 */
public final class Wheel {
	/** How long the wheel spins. */
	public static final long SPIN_MS = 4800;

	/** The pot wedge's value in {@link #wedges()}. */
	public static final int POT = -1;

	public record Spin(int seq, int wedge, int prize, boolean free, boolean grand, long at) {
		public boolean landed(long now) {
			return now - at >= SPIN_MS;
		}
	}

	/** The relay's wedges, until it tells us its own. */
	private int[] wedges = {75, 100, 75, 200, 75, 250, 75, 100, 500, POT, 100, 75, 200, 75, 250, 75, 100, 1000, 75, 2500};
	private int cost = 300;
	/** The lottery pot (-1: not known yet) and the chance of the pot wedge: 1 spin in odds. */
	private int pot = -1, odds = 10_000;
	private long wait = -1, waitAt;
	private boolean known;
	private Spin current;
	/** Where the wheel rests, in turns (0..1), and where the current spin started from. */
	private double rest, from, to;
	private int seq;
	private boolean waiting;
	private long waitingSince;

	private static boolean online() {
		return MinigamesClient.connection().status() == RelayConnection.Status.ONLINE;
	}

	public int[] wedges() {
		return wedges;
	}

	public int cost() {
		return cost;
	}

	public int pot() {
		return pot;
	}

	public int odds() {
		return odds;
	}

	/** The relay has answered at least once (so it knows the wheel). */
	public boolean known() {
		return known;
	}

	/** How long until the free spin is ready (0: ready now, -1: not known yet). */
	public long freeIn() {
		if (wait < 0) return -1;
		return Math.max(0, wait - (MinigamesClient.now() - waitAt));
	}

	public Spin current() {
		return current;
	}

	public boolean waiting() {
		if (waiting && MinigamesClient.now() - waitingSince > 4000) waiting = false;
		return waiting;
	}

	public boolean spinning() {
		return current != null && !current.landed(MinigamesClient.now());
	}

	/** A prize already in the wallet while the wheel is still turning, so the shown balance can wait. */
	public int spinningPrize() {
		return spinning() ? current.prize() - (current.free() ? 0 : cost) : 0;
	}

	public boolean canSpin() {
		return online() && !waiting() && !spinning();
	}

	/** The wheel's angle now, in turns: wedge i sits clockwise from the top at (i .. i+1) / wedges. */
	public double angle(long now) {
		if (current == null) return rest;
		float t = Math.min(1f, (now - current.at()) / (float) SPIN_MS);
		double e = 1 - Math.pow(1 - t, 3.2);
		return from + (to - from) * e;
	}

	public void requestInfo() {
		if (!online()) return;
		JsonObject m = new JsonObject();
		m.addProperty("t", "wheel_info");
		MinigamesClient.connection().send(m);
	}

	public void spin(boolean free) {
		if (!canSpin()) return;
		JsonObject m = new JsonObject();
		m.addProperty("t", "wheel_spin");
		m.addProperty("free", free);
		m.addProperty("seq", ++seq);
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

	public void onInfo(JsonObject msg) {
		known = true;
		waiting = false;
		readCommon(msg);
	}

	private void readCommon(JsonObject msg) {
		try {
			if (msg.has("wedges")) {
				JsonArray a = msg.getAsJsonArray("wedges");
				if (a.size() >= 2 && a.size() <= 60) {
					int[] w = new int[a.size()];
					for (int i = 0; i < w.length; i++) w[i] = Math.max(POT, a.get(i).getAsInt());
					wedges = w;
				}
			}
			if (msg.has("cost")) cost = msg.get("cost").getAsInt();
			if (msg.has("pot")) pot = msg.get("pot").getAsInt();
			if (msg.has("odds")) odds = Math.max(1, msg.get("odds").getAsInt());
			if (msg.has("wait")) {
				wait = Math.max(0, msg.get("wait").getAsLong());
				waitAt = MinigamesClient.now();
			}
		} catch (RuntimeException ignored) {
		}
	}

	/** A spin from the relay (also used by the CI screenshot check). */
	public void onWheel(JsonObject msg) {
		known = true;
		waiting = false;
		readCommon(msg);
		int n = wedges.length;
		int wedge;
		try {
			wedge = Math.floorMod(msg.get("wedge").getAsInt(), n);
		} catch (RuntimeException e) {
			return;
		}
		long now = MinigamesClient.now();
		double start = angle(now);
		start -= Math.floor(start);
		// land with the wedge under the pointer at the top, somewhere inside it, after a few whole turns
		double jitter = (Math.random() - 0.5) * 0.7 / n;
		double target = -((wedge + 0.5) / n + jitter);
		double delta = target - start;
		delta -= Math.floor(delta);
		from = start;
		to = start + 5 + delta;
		rest = to - Math.floor(to);
		current = new Spin(msg.has("seq") ? msg.get("seq").getAsInt() : 0, wedge, msg.has("prize") ? msg.get("prize").getAsInt() : 0,
				msg.has("free") && msg.get("free").getAsBoolean(), msg.has("grand") && msg.get("grand").getAsBoolean(), now);
	}
}
