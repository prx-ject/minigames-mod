package dev.minigames;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import com.google.gson.JsonObject;

import dev.minigames.net.RelayConnection;

/**
 * Coinflip against the house, run by the relay: each flip costs the bet, the relay tosses the coin and
 * pays 2.04x on a correct call straight into the chip wallet. Game thread only.
 */
public final class Coinflip {
	/** What a correct call pays back, in hundredths (the relay has the same number). */
	public static final int PAYOUT_HUNDREDTHS = 204;

	public record Toss(int seq, int bet, int side, int face, int payout, long at) {
		public boolean won() {
			return payout > 0;
		}

		public boolean landed(long now) {
			return now - at >= dev.minigames.game.CoinflipSession.FLIP_MS;
		}
	}

	private final List<Toss> recent = new ArrayList<>();
	private Toss current;
	private int seq;
	private boolean waiting;
	private long waitingSince;

	private static boolean online() {
		return MinigamesClient.connection().status() == RelayConnection.Status.ONLINE;
	}

	/** The toss on screen now (spinning or just landed), or null. */
	public Toss current() {
		return current;
	}

	/** Finished tosses, newest last. */
	public List<Toss> recent() {
		return Collections.unmodifiableList(recent);
	}

	public boolean waiting() {
		if (waiting && MinigamesClient.now() - waitingSince > 4000) waiting = false; // lost answer
		return waiting;
	}

	/** A payout already in the wallet for a coin still spinning, so the shown balance can lag behind it. */
	public int spinningPayout() {
		Toss t = current;
		return t != null && !t.landed(MinigamesClient.now()) ? t.payout() : 0;
	}

	public boolean canFlip() {
		Toss t = current;
		return online() && !waiting() && (t == null || t.landed(MinigamesClient.now()));
	}

	public void flip(int bet, int side) {
		if (!canFlip()) return;
		JsonObject m = new JsonObject();
		m.addProperty("t", "coinflip_flip");
		m.addProperty("bet", bet);
		m.addProperty("side", side == 1 ? "tails" : "heads");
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

	/** A toss from the relay (also used by the CI screenshot check). */
	public void onCoinflip(JsonObject msg) {
		waiting = false;
		int side = "tails".equals(msg.has("side") ? msg.get("side").getAsString() : "") ? 1 : 0;
		int face = "tails".equals(msg.has("result") ? msg.get("result").getAsString() : "") ? 1 : 0;
		if (current != null) {
			recent.add(current);
			if (recent.size() > 10) recent.remove(0);
		}
		current = new Toss(msg.has("seq") ? msg.get("seq").getAsInt() : 0, msg.has("bet") ? msg.get("bet").getAsInt() : 0, side, face,
				msg.has("payout") ? msg.get("payout").getAsInt() : 0, MinigamesClient.now());
	}
}
