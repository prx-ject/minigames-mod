package dev.minigames;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import dev.minigames.net.RelayConnection;

/**
 * Trio Poker (our own three card poker), run by the relay: put down an Ante and, if you like, a Pair Plus
 * bet, look at your three cards, then Play (another Ante) or Fold. The dealer needs Queen high to qualify.
 * The relay deals and keeps the dealer's cards hidden until the hand is over. Cards are 0..51 with rank
 * card % 13 (0 = two .. 12 = ace). Game thread only.
 */
public final class Trio {
	public enum State { NONE, DECIDING, DONE }

	/** Ante bonus and Pair Plus pays (to 1) by hand, from high card up, as on the relay. */
	public static final String[] HANDS = {"High card", "Pair", "Flush", "Straight", "Three of a kind", "Straight flush"};
	public static final int[] ANTE_BONUS = {0, 0, 0, 2, 8, 10};
	public static final int[] PAIR_PLUS = {0, 1, 4, 7, 35, 40};

	private String id = "";
	private State state = State.NONE;
	private int ante, pair, payout, bonus, pairWin, staked;
	private final List<Integer> cards = new ArrayList<>(), dealer = new ArrayList<>();
	private String hand = "", dealerHand = "", outcome = "";
	private boolean played, qualifies;
	private boolean pending;
	private long pendingAt, changedAt;

	private static boolean online() {
		return MinigamesClient.connection().status() == RelayConnection.Status.ONLINE;
	}

	public State state() {
		return state;
	}

	public int ante() {
		return ante;
	}

	public int pair() {
		return pair;
	}

	public int payout() {
		return payout;
	}

	public int bonus() {
		return bonus;
	}

	public int pairWin() {
		return pairWin;
	}

	/** Everything put down on the hand (Ante, Pair Plus and the Play bet if made). */
	public int staked() {
		return staked;
	}

	public List<Integer> cards() {
		return Collections.unmodifiableList(cards);
	}

	public List<Integer> dealer() {
		return Collections.unmodifiableList(dealer);
	}

	public String hand() {
		return hand;
	}

	public String dealerHand() {
		return dealerHand;
	}

	/** fold, noqualify, win, push or lose. */
	public String outcome() {
		return outcome;
	}

	public boolean played() {
		return played;
	}

	public boolean qualifies() {
		return qualifies;
	}

	public long changedAt() {
		return changedAt;
	}

	public boolean busy() {
		return pending && online() && MinigamesClient.now() - pendingAt < 5000;
	}

	private void send(JsonObject m) {
		MinigamesClient.connection().send(m);
		pending = true;
		pendingAt = MinigamesClient.now();
	}

	public void deal(int anteBet, int pairBet) {
		if (!online() || busy() || state == State.DECIDING) return;
		JsonObject m = new JsonObject();
		m.addProperty("t", "trio_deal");
		m.addProperty("ante", anteBet);
		m.addProperty("pair", pairBet);
		send(m);
	}

	public void act(boolean play) {
		if (!online() || busy() || state != State.DECIDING) return;
		JsonObject m = new JsonObject();
		m.addProperty("t", "trio_act");
		m.addProperty("id", id);
		m.addProperty("play", play);
		send(m);
	}

	void onConnected() {
		pending = false;
		JsonObject m = new JsonObject();
		m.addProperty("t", "trio_resume");
		MinigamesClient.connection().send(m);
	}

	void onDisconnected() {
		pending = false;
	}

	void onError() {
		pending = false;
	}

	private static void readCards(JsonObject msg, String key, List<Integer> out) {
		out.clear();
		if (msg.has(key) && msg.get(key).isJsonArray()) {
			for (JsonElement e : msg.getAsJsonArray(key)) {
				try {
					out.add(Math.floorMod(e.getAsInt(), 52));
				} catch (RuntimeException ignored) {
				}
			}
		}
	}

	/** A hand from the relay (also used by the CI screenshot check). */
	public void onTrio(JsonObject msg) {
		State before = state;
		id = HiLo.str(msg, "id");
		ante = HiLo.num(msg, "ante", 0);
		pair = HiLo.num(msg, "pair", 0);
		payout = HiLo.num(msg, "payout", 0);
		bonus = HiLo.num(msg, "bonus", 0);
		pairWin = HiLo.num(msg, "pairWin", 0);
		staked = HiLo.num(msg, "staked", ante + pair);
		readCards(msg, "cards", cards);
		readCards(msg, "dealer", dealer);
		hand = HiLo.str(msg, "hand");
		dealerHand = HiLo.str(msg, "dealerHand");
		outcome = HiLo.str(msg, "outcome");
		played = msg.has("played") && msg.get("played").getAsBoolean();
		qualifies = msg.has("qualifies") && msg.get("qualifies").getAsBoolean();
		state = "deciding".equals(HiLo.str(msg, "state")) ? State.DECIDING : "done".equals(HiLo.str(msg, "state")) ? State.DONE : State.NONE;
		pending = false;
		changedAt = MinigamesClient.now();
		if (state == State.DONE && before == State.DECIDING) {
			if (payout > staked) Sounds.sting(1);
			else if (payout < staked && played) Sounds.sting(-1);
			else Sounds.game(net.minecraft.sounds.SoundEvents.UI_BUTTON_CLICK.value(), 0.9f, 0.3f);
		} else if (state == State.DECIDING && before != State.DECIDING) {
			Sounds.game(net.minecraft.sounds.SoundEvents.UI_BUTTON_CLICK.value(), 1.4f, 0.3f);
		}
	}

	/** Back to the bet picker after a finished hand. */
	public void clear() {
		if (state == State.DONE) state = State.NONE;
	}
}
