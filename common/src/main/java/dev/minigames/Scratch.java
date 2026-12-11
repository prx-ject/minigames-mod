package dev.minigames;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import dev.minigames.net.RelayConnection;

/**
 * Scratch-off tickets, run by the relay: buying one costs its price, and the relay prints the ticket and
 * pays any prize into the chip wallet straight away. Here we only keep the foil: which bits of the 3x3
 * card have been scratched, so the ticket survives closing the screen. Game thread only.
 */
public final class Scratch {
	public static final int[] PRICES = {10, 50, 250};
	/** Prize per symbol (the Slots symbols: berry, bell, coin, gem, star, crown), times the ticket price. */
	public static final int[] MULTS = {1, 2, 5, 10, 50, 500};
	/** The foil is a MASK x MASK grid of bits, CELL per symbol. */
	public static final int CELL = 20, MASK = CELL * 3;
	/** A symbol pops out once this much of its foil is gone. */
	private static final float REVEAL_AT = 0.55f;

	/** Lottery tickets: the prize for three of each symbol (the last symbol is the whole pot). */
	public static final int[] LOTTERY_PRIZES = {500, 1000, 2500, 5000, 10_000, 50_000};
	public static final int LOTTERY_POT_SYMBOL = 6;

	public record Ticket(int seq, int price, int[] grid, int win, int[] cells, int mult, int payout, boolean lottery, boolean grand) {
		public boolean winning(int cell) {
			for (int c : cells) if (c == cell) return true;
			return false;
		}
	}

	private Ticket ticket;
	private final boolean[] scratched = new boolean[MASK * MASK];
	private final boolean[] revealed = new boolean[9];
	/** Bumped whenever the foil changes, so the screen knows to re-upload its texture. */
	private int foilVersion;
	private int seq;
	private boolean waiting;
	private long waitingSince;
	/** The last buy got no answer: the relay is too old to know scratch-offs. */
	private boolean noAnswer;
	/** The lottery as the relay last told it (pot -1: not known yet). */
	private int lotteryPot = -1, lotteryPrice = 1000, lotteryLeft = -1, lotteryDaily = 10, lotteryKeep = 100, lotteryOdds = 10_000;

	public int lotteryPot() {
		return lotteryPot;
	}

	public int lotteryPrice() {
		return lotteryPrice;
	}

	/** Tickets I can still buy today (-1: not known yet). */
	public int lotteryLeft() {
		return lotteryLeft;
	}

	public int lotteryDaily() {
		return lotteryDaily;
	}

	/** Chips that must be left over after buying a ticket. */
	public int lotteryKeep() {
		return lotteryKeep;
	}

	public int lotteryOdds() {
		return lotteryOdds;
	}

	public void requestLottery() {
		if (!online()) return;
		JsonObject m = new JsonObject();
		m.addProperty("t", "lottery_info");
		MinigamesClient.connection().send(m);
	}

	public void buyLottery() {
		if (!canBuy()) return;
		JsonObject m = new JsonObject();
		m.addProperty("t", "lottery_buy");
		m.addProperty("seq", ++seq);
		MinigamesClient.connection().send(m);
		waiting = true;
		waitingSince = MinigamesClient.now();
	}

	public void onLottery(JsonObject msg) {
		try {
			if (msg.has("pot")) lotteryPot = msg.get("pot").getAsInt();
			if (msg.has("price")) lotteryPrice = msg.get("price").getAsInt();
			if (msg.has("left")) lotteryLeft = msg.get("left").getAsInt();
			if (msg.has("daily")) lotteryDaily = msg.get("daily").getAsInt();
			if (msg.has("keep")) lotteryKeep = msg.get("keep").getAsInt();
			if (msg.has("odds")) lotteryOdds = msg.get("odds").getAsInt();
		} catch (RuntimeException ignored) {
		}
	}

	private static boolean online() {
		return MinigamesClient.connection().status() == RelayConnection.Status.ONLINE;
	}

	public Ticket ticket() {
		return ticket;
	}

	public boolean scratched(int x, int y) {
		return scratched[y * MASK + x];
	}

	public boolean revealed(int cell) {
		return revealed[cell];
	}

	public int foilVersion() {
		return foilVersion;
	}

	/** Every symbol is showing. */
	public boolean done() {
		if (ticket == null) return false;
		for (boolean r : revealed) if (!r) return false;
		return true;
	}

	/** A ticket that's been bought but not fully scratched yet. */
	public boolean inPlay() {
		return ticket != null && !done();
	}

	/** The prize already in the wallet for a ticket that isn't scratched yet, so the shown balance can wait. */
	public int hiddenPayout() {
		return inPlay() ? ticket.payout() : 0;
	}

	public boolean waiting() {
		if (waiting && MinigamesClient.now() - waitingSince > 4000) {
			// no answer: older relays quietly ignore messages they don't know
			waiting = false;
			noAnswer = true;
		}
		return waiting;
	}

	public boolean noAnswer() {
		waiting();
		return noAnswer;
	}

	public boolean canBuy() {
		return online() && !waiting() && !inPlay();
	}

	public void buy(int price) {
		if (!canBuy()) return;
		JsonObject m = new JsonObject();
		m.addProperty("t", "scratch_buy");
		m.addProperty("price", price);
		m.addProperty("seq", ++seq);
		MinigamesClient.connection().send(m);
		waiting = true;
		waitingSince = MinigamesClient.now();
	}

	/**
	 * Scratches a line of the foil (mask coordinates) with a round brush. Returns how many bits came off.
	 */
	public int scratch(float x0, float y0, float x1, float y1, float radius) {
		if (!inPlay()) return 0;
		int gone = 0;
		float len = (float) Math.hypot(x1 - x0, y1 - y0);
		int steps = Math.max(1, (int) Math.ceil(len / Math.max(0.5f, radius * 0.5f)));
		for (int i = 0; i <= steps; i++) {
			float f = i / (float) steps;
			gone += dab(x0 + (x1 - x0) * f, y0 + (y1 - y0) * f, radius);
		}
		if (gone > 0) {
			checkCells();
			foilVersion++;
		}
		return gone;
	}

	private int dab(float cx, float cy, float r) {
		int gone = 0;
		int minX = Math.max(0, (int) Math.floor(cx - r)), maxX = Math.min(MASK - 1, (int) Math.ceil(cx + r));
		int minY = Math.max(0, (int) Math.floor(cy - r)), maxY = Math.min(MASK - 1, (int) Math.ceil(cy + r));
		for (int y = minY; y <= maxY; y++) {
			for (int x = minX; x <= maxX; x++) {
				float dx = x + 0.5f - cx, dy = y + 0.5f - cy;
				if (dx * dx + dy * dy > r * r) continue;
				int i = y * MASK + x;
				if (!scratched[i]) {
					scratched[i] = true;
					gone++;
				}
			}
		}
		return gone;
	}

	/** A cell that's mostly scratched shows its symbol, and the rest of its foil falls away. */
	private void checkCells() {
		for (int c = 0; c < 9; c++) {
			if (revealed[c]) continue;
			int ox = (c % 3) * CELL, oy = (c / 3) * CELL, n = 0;
			for (int y = 0; y < CELL; y++) {
				for (int x = 0; x < CELL; x++) if (scratched[(oy + y) * MASK + ox + x]) n++;
			}
			if (n >= CELL * CELL * REVEAL_AT) revealCell(c);
		}
	}

	private void revealCell(int c) {
		revealed[c] = true;
		int ox = (c % 3) * CELL, oy = (c / 3) * CELL;
		for (int y = 0; y < CELL; y++) {
			for (int x = 0; x < CELL; x++) scratched[(oy + y) * MASK + ox + x] = true;
		}
	}

	public void revealAll() {
		if (!inPlay()) return;
		for (int c = 0; c < 9; c++) revealCell(c);
		foilVersion++;
	}

	void onDisconnected() {
		waiting = false;
	}

	void onError() {
		waiting = false;
		noAnswer = false;
	}

	/** Drops the ticket (CI screenshot check only). */
	public void clear() {
		ticket = null;
		waiting = false;
		foilVersion++;
	}

	/** A new ticket from the relay (also used by the CI screenshot check). */
	public void onScratch(JsonObject msg) {
		waiting = false;
		noAnswer = false;
		int[] grid = new int[9];
		int[] cells;
		boolean lottery = msg.has("lottery") && msg.get("lottery").getAsBoolean();
		try {
			JsonArray g = msg.getAsJsonArray("grid");
			if (g.size() != 9) return;
			int top = lottery ? LOTTERY_POT_SYMBOL : MULTS.length - 1;
			for (int i = 0; i < 9; i++) grid[i] = Math.max(0, Math.min(top, g.get(i).getAsInt()));
			JsonArray c = msg.has("cells") ? msg.getAsJsonArray("cells") : new JsonArray();
			cells = new int[c.size()];
			for (int i = 0; i < cells.length; i++) cells[i] = c.get(i).getAsInt();
		} catch (RuntimeException e) {
			return;
		}
		int win = msg.has("win") ? msg.get("win").getAsInt() : -1;
		ticket = new Ticket(msg.has("seq") ? msg.get("seq").getAsInt() : 0, msg.has("price") ? msg.get("price").getAsInt() : 0,
				grid, win, cells, msg.has("mult") ? msg.get("mult").getAsInt() : 0, msg.has("payout") ? msg.get("payout").getAsInt() : 0,
				lottery, msg.has("grand") && msg.get("grand").getAsBoolean());
		java.util.Arrays.fill(scratched, false);
		java.util.Arrays.fill(revealed, false);
		foilVersion++;
	}
}
