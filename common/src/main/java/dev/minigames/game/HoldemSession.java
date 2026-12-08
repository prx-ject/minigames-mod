package dev.minigames.game;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import dev.minigames.MinigamesClient;

/**
 * Texas Hold'em for 2 to 4 players. The relay deals and runs the table (nobody's mod ever sees another
 * player's cards before the showdown), so this session only keeps the table as the relay last sent it
 * ({t:'holdem'}) and sends my actions ({t:'holdem_act'}). Stacks are bought in from each player's chip
 * wallet and go back to it when they leave.
 *
 * <p>Cards are 0-51 as the relay sends them: rank = c % 13 (0 = two ... 12 = ace), suit = c / 13;
 * -1 is a card face down.
 */
public final class HoldemSession extends GameSession {
	public enum Phase { WAITING, BETTING, RESULT, OVER }

	public record Seat(String name, int stack, int bet, int total, boolean folded, boolean allin, boolean left, boolean inHand,
			List<Integer> cards) {
	}

	public record Winner(String name, int amount, String hand) {
	}

	private Phase phase = Phase.WAITING;
	private int hand, pot, currentBet, minRaise, toCall, minRaiseTo, maxRaiseTo;
	private String street = "", toAct = "", button = "", tableWinner = "";
	private long turnEndsAt, changedAt;
	private boolean showdown, myActions;
	private final List<Integer> board = new ArrayList<>();
	private final List<Seat> seats = new ArrayList<>();
	private final List<Winner> winners = new ArrayList<>();

	public HoldemSession(Info info) {
		super(info);
	}

	/** A relay card as the Blackjack card drawing numbers them (rank 0 = ace). */
	public static int drawCard(int c) {
		return (c / 13) * 13 + ((c % 13) + 1) % 13;
	}

	// ----- state -----

	public Phase phase() {
		return phase;
	}

	public int hand() {
		return hand;
	}

	public String street() {
		return street;
	}

	public List<Integer> board() {
		return Collections.unmodifiableList(board);
	}

	public List<Seat> seats() {
		return Collections.unmodifiableList(seats);
	}

	public int pot() {
		return pot;
	}

	public int currentBet() {
		return currentBet;
	}

	public String toAct() {
		return toAct;
	}

	public String button() {
		return button;
	}

	public long turnLeft() {
		return Math.max(0, turnEndsAt - MinigamesClient.now());
	}

	public long changedAt() {
		return changedAt;
	}

	public boolean showdown() {
		return showdown;
	}

	public List<Winner> winners() {
		return Collections.unmodifiableList(winners);
	}

	public String tableWinner() {
		return tableWinner;
	}

	public Seat mySeat() {
		for (Seat s : seats) if (s.name().equalsIgnoreCase(me())) return s;
		return null;
	}

	/** What calling costs me now (0: I can check). */
	public int toCall() {
		return toCall;
	}

	public int minRaiseTo() {
		return minRaiseTo;
	}

	public int maxRaiseTo() {
		return maxRaiseTo;
	}

	@Override
	public boolean isMyTurn() {
		return !isEnded() && !spectating() && phase == Phase.BETTING && myActions && toAct.equalsIgnoreCase(me());
	}

	@Override
	public String statusLine() {
		Seat me = mySeat();
		String chips = me == null ? "" : "  ·  " + me.stack() + " chips";
		return switch (phase) {
			case WAITING -> "Shuffling up" + chips;
			case BETTING -> (isMyTurn() ? "Your turn" : toAct + "'s turn") + chips;
			case RESULT -> resultLine() + chips;
			case OVER -> tableWinner.isEmpty() ? "Table closed" : tableWinner + " won the table";
		};
	}

	/** "Alex wins 120 with a Flush" (or a split pot). */
	public String resultLine() {
		if (winners.isEmpty()) return "Hand over";
		if (winners.size() == 1) {
			Winner w = winners.get(0);
			String who = w.name().equalsIgnoreCase(me()) ? "You win " : w.name() + " wins ";
			return who + w.amount() + (w.hand() != null && showdown ? " with " + article(w.hand()) : "");
		}
		List<String> names = new ArrayList<>();
		for (Winner w : winners) names.add(w.name().equalsIgnoreCase(me()) ? "you" : w.name());
		return "Split pot: " + String.join(", ", names);
	}

	private static String article(String hand) {
		return switch (hand) {
			case "Two pair", "Three of a kind", "Four of a kind", "High card" -> hand.toLowerCase();
			default -> "a " + hand.toLowerCase();
		};
	}

	// ----- actions -----

	public void fold() {
		act("fold", -1);
	}

	public void checkOrCall() {
		act(toCall > 0 ? "call" : "check", -1);
	}

	public void raiseTo(int amount) {
		act(amount >= maxRaiseTo ? "allin" : "raise", amount);
	}

	public void allIn() {
		act("allin", -1);
	}

	private void act(String action, int amount) {
		if (!isMyTurn()) return;
		JsonObject m = new JsonObject();
		m.addProperty("t", "holdem_act");
		m.addProperty("id", id());
		m.addProperty("action", action);
		if (amount >= 0) m.addProperty("amount", amount);
		MinigamesClient.connection().send(m);
		myActions = false; // until the relay's next table arrives
	}

	// ----- relay -----

	@Override
	public void onData(JsonObject data) {
		// Hold'em has no peer data: the relay sends the table itself
	}

	/** The table from the relay (also used by the CI screenshot check). */
	public void onTable(JsonObject msg) {
		int handBefore = hand;
		Phase before = phase;
		boolean wasMine = isMyTurn();
		hand = num(msg, "hand", hand);
		phase = switch (str(msg, "phase")) {
			case "betting" -> Phase.BETTING;
			case "result" -> Phase.RESULT;
			case "over" -> Phase.OVER;
			default -> Phase.WAITING;
		};
		street = str(msg, "street");
		pot = num(msg, "pot", 0);
		currentBet = num(msg, "currentBet", 0);
		minRaise = num(msg, "minRaise", 10);
		toAct = str(msg, "toAct");
		button = str(msg, "button");
		turnEndsAt = MinigamesClient.now() + num(msg, "turnLeft", 0);
		board.clear();
		for (JsonElement e : array(msg, "board")) board.add(e.getAsInt());
		seats.clear();
		for (JsonElement e : array(msg, "seats")) {
			if (!e.isJsonObject()) continue;
			JsonObject o = e.getAsJsonObject();
			List<Integer> cards = new ArrayList<>();
			for (JsonElement c : array(o, "cards")) cards.add(c.getAsInt());
			seats.add(new Seat(str(o, "name"), num(o, "stack", 0), num(o, "bet", 0), num(o, "total", 0), bool(o, "folded"),
					bool(o, "allin"), bool(o, "left"), bool(o, "inHand"), cards));
		}
		JsonObject you = msg.has("you") && msg.get("you").isJsonObject() ? msg.getAsJsonObject("you") : null;
		toCall = you == null ? 0 : num(you, "toCall", 0);
		minRaiseTo = you == null ? 0 : num(you, "minRaiseTo", 0);
		maxRaiseTo = you == null ? 0 : num(you, "maxRaiseTo", 0);
		myActions = you != null;
		winners.clear();
		showdown = false;
		tableWinner = "";
		if (msg.has("result") && msg.get("result").isJsonObject()) {
			JsonObject r = msg.getAsJsonObject("result");
			showdown = bool(r, "showdown");
			tableWinner = str(r, "tableWinner");
			for (JsonElement e : array(r, "winners")) {
				if (!e.isJsonObject()) continue;
				JsonObject w = e.getAsJsonObject();
				winners.add(new Winner(str(w, "name"), num(w, "amount", 0), w.has("hand") && !w.get("hand").isJsonNull() ? str(w, "hand") : null));
			}
		}
		if (hand != handBefore || phase != before) changedAt = MinigamesClient.now();
		if (!wasMine && isMyTurn()) {
			if (!dev.minigames.MinigamesState.isShowing(this)) MinigamesClient.state().notice("Your turn", game().name() + "  ·  " + statusLine(), game().accent());
			dev.minigames.Sounds.yourTurn();
		}
		if (phase == Phase.OVER && !isEnded()) {
			markEnded(tableWinner.isEmpty() ? "The table closed" : (tableWinner.equalsIgnoreCase(me()) ? "You" : tableWinner) + " won the table");
		}
	}

	private static Iterable<JsonElement> array(JsonObject o, String key) {
		return o.has(key) && o.get(key).isJsonArray() ? o.getAsJsonArray(key) : List.of();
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

	private static boolean bool(JsonObject o, String key) {
		try {
			return o.has(key) && o.get(key).getAsBoolean();
		} catch (RuntimeException ex) {
			return false;
		}
	}
}
