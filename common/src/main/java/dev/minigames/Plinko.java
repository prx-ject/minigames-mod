package dev.minigames;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import dev.minigames.net.RelayConnection;

/**
 * Plinko, a casino game run by the relay: each drop costs the bet, the relay picks all 12 bounces, pays
 * the slot's multiplier into the chip wallet straight away and sends the path back so the screen can
 * animate the ball. Several balls can be in the air at once. Game thread only.
 */
public final class Plinko {
	public static final int ROWS = 12, SLOTS = ROWS + 1;
	public static final String[] RISKS = {"low", "medium", "high"};
	/** Multipliers in tenths, slot 0 to 12; the relay has the same tables. */
	private static final int[][] TABLES = {
			half(90, 35, 17, 14, 11, 10, 6),
			half(220, 80, 40, 21, 12, 6, 4),
			half(1120, 215, 72, 25, 9, 2, 2)};
	/** How long one ball takes from the top to its slot. */
	public static final long ROW_MS = 115, DROP_MS = ROW_MS * (ROWS + 1);
	/** The relay allows about 40 messages a second; keep well under it. */
	private static final long MIN_GAP_MS = 140;
	private static final int MAX_IN_AIR = 12;

	public record Ball(int seq, int bet, int risk, int[] path, int slot, double mult, int payout, long startAt) {
		public boolean landed(long now) {
			return now - startAt >= DROP_MS;
		}
	}

	private final List<Ball> balls = new ArrayList<>();
	/** Finished drops, newest last (for the results strip). */
	private final List<Ball> recent = new ArrayList<>();
	private int seq, waiting;
	private long lastDropAt, waitingSince;
	/** Balls still to send from a multi-ball drop, sent one by one as canDrop allows. */
	private int queued, queuedBet, queuedRisk;

	private static int[] half(int... h) {
		int[] out = new int[h.length * 2 - 1];
		for (int i = 0; i < h.length; i++) {
			out[i] = h[i];
			out[out.length - 1 - i] = h[i];
		}
		return out;
	}

	/** The multiplier (in tenths) for a slot at a risk level. */
	public static int tenths(int risk, int slot) {
		return TABLES[Math.max(0, Math.min(2, risk))][slot];
	}

	private static boolean online() {
		return MinigamesClient.connection().status() == RelayConnection.Status.ONLINE;
	}

	/** Balls still falling or just landed (the screen drops them once their slot flash is over). */
	public List<Ball> balls() {
		pump();
		prune();
		return Collections.unmodifiableList(balls);
	}

	/** Balls whose slot flash is over move to the results strip. */
	private void prune() {
		long now = MinigamesClient.now();
		balls.removeIf(b -> {
			if (now - b.startAt() <= DROP_MS + 600) return false;
			recent.add(b);
			if (recent.size() > 8) recent.remove(0);
			return true;
		});
	}

	public List<Ball> recent() {
		prune();
		long now = MinigamesClient.now();
		List<Ball> out = new ArrayList<>(recent);
		for (Ball b : balls) if (b.landed(now)) out.add(b);
		return out.size() > 8 ? out.subList(out.size() - 8, out.size()) : out;
	}

	/** Payouts already in the wallet for balls still in the air, so the shown balance can lag behind them. */
	public int inAirPayout() {
		long now = MinigamesClient.now();
		int n = 0;
		for (Ball b : balls) if (!b.landed(now)) n += b.payout();
		return n;
	}

	public boolean canDrop() {
		long now = MinigamesClient.now();
		if (waiting > 0 && now - waitingSince > 4000) waiting = 0; // lost answer
		int inAir = 0;
		for (Ball b : balls) if (!b.landed(now)) inAir++;
		return online() && now - lastDropAt >= MIN_GAP_MS && inAir + waiting < MAX_IN_AIR;
	}

	/** A multi-ball drop is still sending its balls. */
	public boolean busy() {
		return queued > 0;
	}

	public int queued() {
		return queued;
	}

	/** Drops n balls of bet each, a short gap apart (the screen calls {@link #balls()} every frame, which sends them). */
	public void dropMany(int bet, int risk, int n) {
		if (busy() || !canDrop()) return;
		drop(bet, risk);
		queued = Math.max(0, Math.min(MAX_IN_AIR, n) - 1);
		queuedBet = bet;
		queuedRisk = risk;
	}

	/** Sends the next queued ball when the gap allows; stops if the wallet can't pay for it. */
	private void pump() {
		if (queued <= 0) return;
		if (!online() || MinigamesClient.state().wallet().chips() < queuedBet) {
			queued = 0;
			return;
		}
		if (canDrop()) {
			queued--;
			drop(queuedBet, queuedRisk);
		}
	}

	public void drop(int bet, int risk) {
		if (!canDrop()) return;
		JsonObject m = new JsonObject();
		m.addProperty("t", "plinko_drop");
		m.addProperty("bet", bet);
		m.addProperty("risk", RISKS[Math.max(0, Math.min(2, risk))]);
		m.addProperty("seq", ++seq);
		MinigamesClient.connection().send(m);
		lastDropAt = MinigamesClient.now();
		if (waiting++ == 0) waitingSince = lastDropAt;
	}

	void onDisconnected() {
		waiting = 0;
		queued = 0;
	}

	void onError() {
		waiting = 0;
		queued = 0;
	}

	/** A ball from the relay (also used by the CI screenshot check). */
	public void onPlinko(JsonObject msg) {
		if (waiting > 0) waiting--;
		int[] path = new int[ROWS];
		try {
			int i = 0;
			for (JsonElement e : msg.getAsJsonArray("path")) {
				if (i < ROWS) path[i++] = e.getAsInt() == 1 ? 1 : 0;
			}
		} catch (RuntimeException e) {
			return;
		}
		int slot = 0;
		for (int p : path) slot += p;
		int risk = 0;
		String r = msg.has("risk") ? msg.get("risk").getAsString() : "low";
		for (int i = 0; i < RISKS.length; i++) if (RISKS[i].equals(r)) risk = i;
		int payout = msg.has("payout") ? msg.get("payout").getAsInt() : 0;
		int bet = msg.has("bet") ? msg.get("bet").getAsInt() : 0;
		long now = MinigamesClient.now();
		balls.add(new Ball(msg.has("seq") ? msg.get("seq").getAsInt() : 0, bet, risk, path, slot, tenths(risk, slot) / 10.0, payout, now));
	}
}
