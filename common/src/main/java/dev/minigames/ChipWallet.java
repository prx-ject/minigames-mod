package dev.minigames;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import dev.minigames.game.Games;
import dev.minigames.net.RelayConnection;

/**
 * My casino chips, kept by the relay so they carry over between tables and computers. Blackjack tables
 * start from each player's wallet, and every bet and payout of mine is sent as {t:'chips_add'}. A broke
 * wallet (under the minimum bet) is topped back up to {@link #refill()} chips by the relay. An older relay
 * never answers {t:'chips'}: then {@link #known()} stays false and Blackjack plays with practice chips.
 * Game thread only.
 */
public final class ChipWallet {
	private int chips = -1;
	private int refill = 100;

	private static boolean online() {
		return MinigamesClient.connection().status() == RelayConnection.Status.ONLINE;
	}

	/** True once the relay has told us the balance on this connection. */
	public boolean known() {
		return chips >= 0 && online();
	}

	/** The balance as the relay last sent it (-1 when unknown). */
	public int chips() {
		return chips;
	}

	/** What a broke player is topped up to. */
	public int refill() {
		return refill;
	}

	/** Asks for the balance (the relay tops up a broke wallet when asked). */
	public void request() {
		if (!online()) return;
		JsonObject m = new JsonObject();
		m.addProperty("t", "chips");
		MinigamesClient.connection().send(m);
	}

	/**
	 * Chips won (positive) or lost (negative) at a table. settled: none of my chips are on the table any
	 * more, so the relay may top up a broke wallet. Our copy moves straight away; the relay's answer
	 * corrects it.
	 */
	public void add(String game, int delta, boolean settled) {
		add(game, delta, settled, 0);
	}

	/** The lottery tax on a win over {@link #TAX_OVER} chips of profit: 1%, as the relay takes it. */
	public static final int TAX_OVER = 200;

	public static int tax(int profit) {
		return profit > TAX_OVER ? profit / 100 : 0;
	}

	/** As above; tax: chips already taken off this win for the lottery pot (the relay adds them to it). */
	public void add(String game, int delta, boolean settled, int tax) {
		if (!known()) return;
		chips = Math.max(0, chips + delta);
		JsonObject m = new JsonObject();
		m.addProperty("t", "chips_add");
		m.addProperty("game", game);
		m.addProperty("delta", delta);
		if (settled) m.addProperty("settled", true);
		if (tax > 0) m.addProperty("tax", tax);
		MinigamesClient.connection().send(m);
	}

	/** Gives chips to a friend who's online; the relay answers with chips_sent (or an error). */
	public void send(String to, int amount) {
		if (!known() || amount < 1) return;
		JsonObject m = new JsonObject();
		m.addProperty("t", "chips_send");
		m.addProperty("to", to);
		m.addProperty("amount", amount);
		MinigamesClient.connection().send(m);
	}

	/** The most I can give away: the relay makes me keep the refill amount. */
	/** Pays chips to prank another player (the relay checks the price and a cooldown). */
	public void prank(String to, String effect) {
		if (!known()) return;
		JsonObject m = new JsonObject();
		m.addProperty("t", "prank_buy");
		m.addProperty("to", to);
		m.addProperty("effect", effect);
		MinigamesClient.connection().send(m);
	}

	public int sendable() {
		return Math.max(0, chips - refill);
	}

	void onConnected() {
		chips = -1;
		request();
	}

	void onDisconnected() {
		chips = -1;
	}

	void onChips(JsonObject msg, MinigamesState state) {
		int c = num(msg, "chips", -1);
		if (c < 0) return;
		chips = c;
		refill = Math.max(1, num(msg, "refill", refill));
		boolean refilled = false;
		try {
			refilled = msg.has("refilled") && msg.get("refilled").getAsBoolean();
		} catch (RuntimeException ignored) {
		}
		if (refilled) {
			state.notice("Out of chips", "Here are " + c + " chips to build back up", Games.BLACKJACK.accent());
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
