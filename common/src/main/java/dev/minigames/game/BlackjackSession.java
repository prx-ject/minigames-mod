package dev.minigames.game;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HexFormat;
import java.util.List;
import java.util.Random;

import com.google.gson.JsonObject;

import dev.minigames.MinigamesClient;
import dev.minigames.Stats;

/**
 * Blackjack for 1 to 4 players against an automatic house.
 *
 * <p>Fair cards without trusting anyone: with every bet, a player commits to a random seed; once all
 * bets are in, everyone reveals, and the seeds (seat order) shuffle the shoe for that round. Every
 * client then deals exactly the same cards, plays the dealer by the same fixed rule and pays out the
 * same way, so all clients stay in step and check every action they receive.
 *
 * <p>House rules: 6 decks (the shoe is refilled when under a quarter is left), dealer hits soft 16 or
 * less and stands on all 17s, blackjack pays 3:2, double on any first two cards, split once, no
 * insurance or surrender. A player without the minimum bet sits out.
 *
 * <p>Chips: with the updated relay, every seat starts from that player's chip wallet (sent in the start
 * message), and my bets and payouts go back to my wallet as they happen, so leaving mid-hand forfeits the
 * bet. With an older relay (or offline) everyone starts with 1000 practice chips that aren't kept.
 */
public final class BlackjackSession extends GameSession {
	/** Blackjack is against the house: hands won aren't announced in chat. */
	@Override
	protected boolean announcesWins() {
		return false;
	}

	public static final int START_CHIPS = 1000, MIN_BET = 10;
	public static final int DECKS = 6, SHOE = 52 * DECKS, RESHUFFLE_BELOW = SHOE / 4;
	/** Time between cards in the opening deal and between the dealer's draws (ms), for the screen. */
	public static final int DEAL_MS = 230, DEALER_MS = 520;

	public enum Phase { BETTING, REVEAL, PLAYING, OVER }

	public enum Result { NONE, WIN, LOSE, PUSH, BLACKJACK, BUST }

	/** One hand of cards with its bet (a split makes two). */
	public static final class Hand {
		private final List<Integer> cards = new ArrayList<>();
		private final List<Long> times = new ArrayList<>();
		private int bet;
		private boolean done, doubled, fromSplit;
		private Result result = Result.NONE;

		public List<Integer> cards() {
			return Collections.unmodifiableList(cards);
		}

		/** When each card was dealt (it may lie in the future while the deal animates). */
		public long dealtAt(int i) {
			return times.get(i);
		}

		public int bet() {
			return bet;
		}

		public boolean done() {
			return done;
		}

		public boolean doubled() {
			return doubled;
		}

		public Result result() {
			return result;
		}

		public int total() {
			return BlackjackSession.total(cards);
		}

		public boolean soft() {
			return BlackjackSession.soft(cards);
		}

		/** A two-card 21 that wasn't made by splitting. */
		public boolean blackjack() {
			return !fromSplit && cards.size() == 2 && total() == 21;
		}

		public boolean bust() {
			return total() > 21;
		}
	}

	/** One player at the table. Seats stay after their player leaves, marked inactive. */
	public static final class Seat {
		private final String name;
		private boolean active = true;
		private int chips = START_CHIPS;
		/** This round: amount bet (0 = not betting), commitment and revealed seed. */
		private int bet;
		private String hash, seed;
		private final List<Hand> hands = new ArrayList<>();
		/** Chips won or lost in the last settled round. */
		private int lastDelta;
		private boolean recorded;

		Seat(String name) {
			this.name = name;
		}

		public String name() {
			return name;
		}

		public boolean active() {
			return active;
		}

		public int chips() {
			return chips;
		}

		public int bet() {
			return bet;
		}

		public boolean hasBet() {
			return bet > 0;
		}

		public List<Hand> hands() {
			return Collections.unmodifiableList(hands);
		}

		public int lastDelta() {
			return lastDelta;
		}

		/** Can bet this round. */
		public boolean canPlay() {
			return active && chips >= MIN_BET;
		}
	}

	private static final SecureRandom RANDOM = new SecureRandom();

	private final List<Seat> seats = new ArrayList<>();
	private final int meIdx;
	private int round = 1;
	private Phase phase = Phase.BETTING;
	private final List<Integer> shoe = new ArrayList<>();
	private boolean reshuffled;
	private final Hand dealer = new Hand();
	/** When the hole card turns over (Long.MAX_VALUE while it's hidden). */
	private long holeShownAt = Long.MAX_VALUE;
	/** When the round's results can be shown (after the dealer's cards have landed). */
	private long settledAt = Long.MAX_VALUE;
	private int turnSeat = -1, turnHand;
	private String mySeed, myNonce;
	private boolean revealSent;
	private String message = "";
	private long messageAt;
	private long phaseAt = MinigamesClient.now();
	private boolean dealt;
	/** My chips are my relay wallet: bets and payouts are sent to it. */
	private boolean wallet;

	public BlackjackSession(Info info) {
		super(info);
		for (String p : info.players()) seats.add(new Seat(p));
		int mine = indexOf(info.me());
		if (spectating()) {
			mine = -1;
		} else if (mine < 0) {
			seats.add(new Seat(info.me()));
			mine = seats.size() - 1;
		}
		meIdx = mine;
		refillShoe();
	}

	/**
	 * Seats start from each player's wallet ({name lower case: chips}; missing players keep the default).
	 * linked: my own chips are my wallet (false for spectators).
	 */
	public void useWallet(java.util.Map<String, Integer> start, boolean linked) {
		if (dealt || round > 1) return;
		java.util.Map<String, Integer> lower = new java.util.HashMap<>();
		start.forEach((k, v) -> lower.put(k.toLowerCase(java.util.Locale.ROOT), v));
		for (Seat s : seats) {
			Integer c = lower.get(s.name.toLowerCase(java.util.Locale.ROOT));
			if (c != null && c >= 0) s.chips = c;
		}
		Seat me = mySeat();
		wallet = linked && me != null && lower.containsKey(me.name.toLowerCase(java.util.Locale.ROOT))
				&& (kind() == Kind.PLAY || kind() == Kind.SOLO);
		checkTableOver();
	}

	/** True when my chips are kept by the relay (they carry over to the next table). */
	public boolean usesWallet() {
		return wallet;
	}

	/** Sends a change to my seat's chips to my wallet. */
	private void walletAdd(Seat st, int delta, boolean settled) {
		walletAdd(st, delta, settled, 0);
	}

	private void walletAdd(Seat st, int delta, boolean settled, int tax) {
		if (!wallet || st != mySeat() || (delta == 0 && !settled)) return;
		MinigamesClient.state().wallet().add(game().id(), delta, settled, tax);
	}

	// ----- state for the screen -----

	public Phase phase() {
		return phase;
	}

	public long phaseAt() {
		return phaseAt;
	}

	public List<Seat> seats() {
		return Collections.unmodifiableList(seats);
	}

	public int meIndex() {
		return meIdx;
	}

	public Seat mySeat() {
		return meIdx < 0 ? null : seats.get(meIdx);
	}

	public Hand dealer() {
		return dealer;
	}

	/** True once a round has been dealt (the table shows the last round's cards until the next deal). */
	public boolean dealt() {
		return dealt;
	}

	public long holeShownAt() {
		return holeShownAt;
	}

	public long settledAt() {
		return settledAt;
	}

	public int turnSeat() {
		return phase == Phase.PLAYING ? turnSeat : -1;
	}

	public int turnHand() {
		return turnHand;
	}

	public int shoeLeft() {
		return shoe.size();
	}

	public boolean solo() {
		return seats.size() == 1;
	}

	public String message() {
		return MinigamesClient.now() - messageAt < 6000 ? message : "";
	}

	public int round() {
		return round;
	}

	@Override
	public boolean isMyTurn() {
		if (isEnded() || meIdx < 0 || !mySeat().active) return false;
		return switch (phase) {
			case BETTING -> mySeat().canPlay() && !mySeat().hasBet();
			case PLAYING -> turnSeat == meIdx;
			default -> false;
		};
	}

	@Override
	public String statusLine() {
		if (isEnded()) return "Ended";
		Seat me = mySeat();
		String chips = me == null ? "" : "  ·  " + me.chips + " chips";
		return switch (phase) {
			case BETTING -> (me != null && me.canPlay() && !me.hasBet() ? "Place your bet" : "Waiting for bets") + chips;
			case REVEAL -> "Shuffling" + chips;
			case PLAYING -> (turnSeat == meIdx ? "Your turn" : seats.get(turnSeat).name + "'s turn") + chips;
			case OVER -> message.isEmpty() ? "Table closed" : message;
		};
	}

	/** What my hand under play can do right now. */
	public boolean canHit() {
		Hand h = myHand();
		return h != null && !h.done;
	}

	public boolean canDouble() {
		Hand h = myHand();
		return h != null && !h.done && h.cards.size() == 2 && mySeat().chips >= h.bet;
	}

	public boolean canSplit() {
		Hand h = myHand();
		Seat s = mySeat();
		return h != null && !h.done && s.hands.size() == 1 && h.cards.size() == 2
				&& value(h.cards.get(0)) == value(h.cards.get(1)) && s.chips >= h.bet;
	}

	private Hand myHand() {
		if (isEnded() || phase != Phase.PLAYING || meIdx < 0 || turnSeat != meIdx) return null;
		Seat s = mySeat();
		return turnHand < s.hands.size() ? s.hands.get(turnHand) : null;
	}

	// ----- cards -----

	/** Rank 0..12 (A, 2..10, J, Q, K). */
	public static int rank(int card) {
		return card % 13;
	}

	/** Suit 0..3: spades, hearts, diamonds, clubs. */
	public static int suit(int card) {
		return (card / 13) % 4;
	}

	public static String rankLabel(int card) {
		int r = rank(card);
		return switch (r) {
			case 0 -> "A";
			case 10 -> "J";
			case 11 -> "Q";
			case 12 -> "K";
			default -> String.valueOf(r + 1);
		};
	}

	/** Blackjack value with aces as 11. */
	public static int value(int card) {
		int r = rank(card);
		return r == 0 ? 11 : r >= 9 ? 10 : r + 1;
	}

	public static int total(List<Integer> cards) {
		int t = 0, aces = 0;
		for (int c : cards) {
			t += value(c);
			if (rank(c) == 0) aces++;
		}
		while (t > 21 && aces-- > 0) t -= 10;
		return t;
	}

	/** True when an ace still counts as 11. */
	public static boolean soft(List<Integer> cards) {
		int hard = 0;
		boolean ace = false;
		for (int c : cards) {
			hard += rank(c) == 0 ? 1 : value(c);
			ace |= rank(c) == 0;
		}
		return ace && hard + 10 <= 21;
	}

	/** The house rule: hit soft 16 or less, stand on every 17. */
	public static boolean dealerHits(List<Integer> cards) {
		return total(cards) < 17;
	}

	private void refillShoe() {
		shoe.clear();
		for (int d = 0; d < DECKS; d++) {
			for (int c = 0; c < 52; c++) shoe.add(c);
		}
	}

	private int draw() {
		if (shoe.isEmpty()) refillShoe(); // can't happen with a quarter of 312 cards in reserve
		return shoe.remove(shoe.size() - 1);
	}

	// ----- betting -----

	/** Places my bet for this round, with my seed commitment. */
	public void placeBet(int amount) {
		if (isEnded() || phase != Phase.BETTING || meIdx < 0) return;
		Seat s = mySeat();
		if (!s.canPlay() || s.hasBet() || amount < MIN_BET || amount > s.chips) return;
		mySeed = randomHex();
		myNonce = randomHex();
		revealSent = false;
		String hash = HexFormat.of().formatHex(sha256(mySeed + ":" + myNonce));
		JsonObject d = data("bet");
		d.addProperty("amount", amount);
		d.addProperty("hash", hash);
		sendData(d);
		applyBet(s, amount, hash);
	}

	private void applyBet(Seat s, int amount, String hash) {
		s.bet = amount;
		s.chips -= amount;
		walletAdd(s, -amount, false);
		s.hash = hash;
		s.seed = null;
		checkAllBet();
	}

	private void checkAllBet() {
		if (phase != Phase.BETTING) return;
		boolean any = false;
		for (Seat s : seats) {
			if (s.canPlay() && !s.hasBet()) return;
			any |= s.active && s.hasBet();
		}
		if (!any) return;
		setPhase(Phase.REVEAL);
		maybeReveal();
	}

	private void maybeReveal() {
		Seat me = mySeat();
		if (phase != Phase.REVEAL || revealSent || me == null || !me.active || !me.hasBet()) {
			maybeDeal();
			return;
		}
		revealSent = true;
		JsonObject d = data("reveal");
		d.addProperty("seed", mySeed);
		d.addProperty("nonce", myNonce);
		sendData(d);
		me.seed = mySeed;
		maybeDeal();
	}

	private void maybeDeal() {
		if (phase != Phase.REVEAL) return;
		List<String> seeds = new ArrayList<>();
		for (Seat s : seats) {
			if (!s.hasBet()) continue;
			if (s.seed == null) {
				if (s.active) return; // still on its way
				continue; // left without revealing: out of this round
			}
			seeds.add(s.seed);
		}
		boolean anyone = false;
		for (Seat s : seats) anyone |= s.active && s.hasBet() && s.seed != null;
		if (!anyone || seeds.isEmpty()) {
			startBetting();
			return;
		}
		deal(sha256(String.join(":", seeds) + ":" + id() + ":" + round));
	}

	// ----- dealing and play -----

	private void deal(byte[] seed) {
		long s = 0;
		for (int i = 0; i < 8; i++) s = (s << 8) | (seed[i] & 0xFF);
		reshuffled = false;
		if (shoe.size() < RESHUFFLE_BELOW) {
			refillShoe();
			reshuffled = true;
		}
		Collections.shuffle(shoe, new Random(s));

		dealt = true;
		dealer.cards.clear();
		dealer.times.clear();
		dealer.result = Result.NONE;
		holeShownAt = Long.MAX_VALUE;
		settledAt = Long.MAX_VALUE;
		List<Seat> in = new ArrayList<>();
		for (Seat st : seats) {
			st.hands.clear();
			st.lastDelta = 0;
			if (st.active && st.hasBet() && st.seed != null) {
				Hand h = new Hand();
				h.bet = st.bet;
				st.hands.add(h);
				in.add(st);
			} else if (st.hasBet() && !st.active) {
				st.bet = 0; // left before the deal
			}
		}
		long t = MinigamesClient.now() + 150;
		int k = 0;
		for (int pass = 0; pass < 2; pass++) {
			for (Seat st : in) give(st.hands.get(0), t + DEAL_MS * k++);
			give(dealer, t + DEAL_MS * k++);
		}
		long afterDeal = t + DEAL_MS * k;
		if (reshuffled) setMessage("Fresh shoe: the cards were reshuffled");

		setPhase(Phase.PLAYING);
		// the dealer checks for blackjack straight away
		if (dealer.total() == 21) {
			holeShownAt = afterDeal;
			settle(afterDeal + 300);
			return;
		}
		for (Seat st : in) {
			Hand h = st.hands.get(0);
			if (h.total() == 21) h.done = true; // blackjack: nothing to decide
		}
		turnSeat = -1;
		turnHand = 0;
		advance(afterDeal);
	}

	private void give(Hand h, long at) {
		h.cards.add(draw());
		h.times.add(at);
	}

	/** Moves to the next hand that still has a decision, or plays the dealer when there's none. */
	private void advance(long fromTime) {
		int s = turnSeat < 0 ? 0 : turnSeat;
		int hIdx = turnSeat < 0 ? 0 : turnHand;
		for (; s < seats.size(); s++, hIdx = 0) {
			Seat st = seats.get(s);
			if (!st.active) continue;
			for (int h = hIdx; h < st.hands.size(); h++) {
				if (!st.hands.get(h).done) {
					turnSeat = s;
					turnHand = h;
					return;
				}
			}
		}
		turnSeat = -1;
		playDealer(fromTime);
	}


	private void playDealer(long fromTime) {
		long t = Math.max(fromTime, MinigamesClient.now()) + 200;
		holeShownAt = t;
		boolean live = false;
		for (Seat st : seats) {
			for (Hand h : st.hands) live |= !h.bust() && !h.blackjack() && st.active;
		}
		if (live) {
			while (dealerHits(dealer.cards)) {
				t += DEALER_MS;
				dealer.cards.add(draw());
				dealer.times.add(t);
			}
		}
		settle(t + 400);
	}

	private void settle(long at) {
		settledAt = at;
		boolean dealerBj = dealer.cards.size() == 2 && dealer.total() == 21;
		int dt = dealer.total();
		for (Seat st : seats) {
			int before = st.chips + totalBets(st);
			int chipsBefore = st.chips;
			for (Hand h : st.hands) {
				if (!st.active) {
					h.result = Result.LOSE;
					continue;
				}
				if (h.bust()) {
					h.result = Result.BUST;
				} else if (h.blackjack()) {
					if (dealerBj) {
						h.result = Result.PUSH;
						st.chips += h.bet;
					} else {
						h.result = Result.BLACKJACK;
						st.chips += h.bet + h.bet * 3 / 2;
					}
				} else if (dealerBj) {
					h.result = Result.LOSE;
				} else if (dt > 21 || h.total() > dt) {
					h.result = Result.WIN;
					st.chips += h.bet * 2;
				} else if (h.total() == dt) {
					h.result = Result.PUSH;
					st.chips += h.bet;
				} else {
					h.result = Result.LOSE;
				}
			}
			// the lottery tax on a win: wallet tables only, worked out the same on every player's screen
			int tax = wallet ? dev.minigames.ChipWallet.tax(st.chips - before) : 0;
			st.chips -= tax;
			st.lastDelta = st.chips - before;
			if (!st.hands.isEmpty()) walletAdd(st, st.chips - chipsBefore, true, tax);
		}
		dealer.result = dealerBj ? Result.BLACKJACK : dt > 21 ? Result.BUST : Result.NONE;
		// wins leaderboard: one per hand of mine that beat the house (a split makes at most two hands)
		Seat mine = mySeat();
		if (mine != null && mine.active) {
			for (int i = 0; i < mine.hands.size(); i++) {
				Result r = mine.hands.get(i).result;
				if (r == Result.WIN || r == Result.BLACKJACK) reportWin(round * 2 + i + 1);
			}
		}
		round++;
		startBetting();
	}

	/** Chips plus whatever is on the table right now. */
	public int worth(Seat st) {
		return st.chips + (phase == Phase.PLAYING ? totalBets(st) : st.bet);
	}

	private static int totalBets(Seat st) {
		int n = 0;
		for (Hand h : st.hands) n += h.bet;
		return n;
	}

	private void startBetting() {
		for (Seat st : seats) {
			st.bet = 0;
			st.hash = null;
			st.seed = null;
		}
		revealSent = false;
		mySeed = myNonce = null;
		turnSeat = -1;
		setPhase(Phase.BETTING);
		checkTableOver();
	}

	/** The table is done when nobody (solo: I) can bet, or only one player can. */
	private void checkTableOver() {
		if (phase == Phase.OVER) return;
		List<Seat> able = new ArrayList<>();
		int active = 0;
		for (Seat st : seats) {
			if (st.active) active++;
			if (st.canPlay()) able.add(st);
		}
		if (solo()) {
			if (able.isEmpty()) finishTable("Out of chips");
			return;
		}
		if (able.isEmpty()) {
			finishTable("Everyone is out of chips");
		} else if (able.size() == 1 && active > 1) {
			finishTable(able.get(0).name + (able.get(0) == mySeat() ? " (you)" : "") + " is the last with chips");
		}
	}

	private void finishTable(String why) {
		setPhase(Phase.OVER);
		setMessage(why);
		recordAll();
	}

	// ----- player actions -----

	public void hit() {
		act("hit");
	}

	public void stand() {
		act("stand");
	}

	public void doubleDown() {
		act("double");
	}

	public void split() {
		act("split");
	}

	private void act(String action) {
		if (myHand() == null) return;
		if (!legal(meIdx, action)) return;
		JsonObject d = data("act");
		d.addProperty("action", action);
		sendData(d);
		apply(meIdx, action);
	}

	private boolean legal(int seat, String action) {
		if (phase != Phase.PLAYING || seat != turnSeat) return false;
		Seat st = seats.get(seat);
		if (turnHand >= st.hands.size()) return false;
		Hand h = st.hands.get(turnHand);
		if (h.done) return false;
		return switch (action) {
			case "hit", "stand" -> true;
			case "double" -> h.cards.size() == 2 && st.chips >= h.bet;
			case "split" -> st.hands.size() == 1 && h.cards.size() == 2 && value(h.cards.get(0)) == value(h.cards.get(1)) && st.chips >= h.bet;
			default -> false;
		};
	}

	private void apply(int seat, String action) {
		Seat st = seats.get(seat);
		Hand h = st.hands.get(turnHand);
		long now = MinigamesClient.now();
		switch (action) {
			case "hit" -> {
				h.cards.add(draw());
				h.times.add(now);
				if (h.total() >= 21) h.done = true;
			}
			case "stand" -> h.done = true;
			case "double" -> {
				st.chips -= h.bet;
				walletAdd(st, -h.bet, false);
				h.bet *= 2;
				h.doubled = true;
				h.cards.add(draw());
				h.times.add(now);
				h.done = true;
			}
			case "split" -> {
				st.chips -= h.bet;
				walletAdd(st, -h.bet, false);
				Hand b = new Hand();
				b.bet = h.bet;
				b.fromSplit = true;
				h.fromSplit = true;
				b.cards.add(h.cards.remove(1));
				b.times.add(now);
				h.times.remove(1);
				st.hands.add(b);
				boolean aces = rank(h.cards.get(0)) == 0;
				h.cards.add(draw());
				h.times.add(now + DEAL_MS);
				b.cards.add(draw());
				b.times.add(now + DEAL_MS * 2L);
				if (aces) {
					h.done = true; // split aces get one card each
					b.done = true;
				} else {
					if (h.total() == 21) h.done = true;
					if (b.total() == 21) b.done = true;
				}
			}
			default -> {
				return;
			}
		}
		advance(now + (action.equals("split") ? DEAL_MS * 2L : 0));
	}

	// ----- messages -----

	@Override
	public void onData(JsonObject data) {
		onData(opponent(), data);
	}

	@Override
	public void onSpectatorData(String from, JsonObject data) {
		onData(from, data);
	}

	@Override
	public void onData(String from, JsonObject data) {
		int idx = indexOf(from);
		if (idx < 0 || idx == meIdx) return;
		if (intOf(data, "round") != round) return;
		Seat s = seats.get(idx);
		if (!s.active) return;
		switch (str(data, "type")) {
			case "bet" -> {
				int amount = intOf(data, "amount");
				if (phase != Phase.BETTING || !s.canPlay() || s.hasBet() || amount < MIN_BET || amount > s.chips || !data.has("hash")) return;
				applyBet(s, amount, str(data, "hash"));
				MinigamesClient.state().onOpponentMoved(this, s.name);
			}
			case "reveal" -> {
				if (phase != Phase.REVEAL || !s.hasBet() || s.seed != null) return;
				String seed = str(data, "seed"), nonce = str(data, "nonce");
				if (!HexFormat.of().formatHex(sha256(seed + ":" + nonce)).equals(s.hash)) {
					MinigamesClient.state().abort(this, s.name + "'s cards didn't verify");
					return;
				}
				s.seed = seed;
				maybeReveal();
			}
			case "act" -> {
				String action = str(data, "action");
				if (!legal(idx, action)) {
					MinigamesClient.state().abort(this, s.name + "'s move didn't verify");
					return;
				}
				apply(idx, action);
				if (phase == Phase.PLAYING && turnSeat == meIdx) MinigamesClient.state().onOpponentMoved(this, s.name);
			}
			default -> {
			}
		}
	}

	@Override
	public void onMemberLeft(String name) {
		int idx = indexOf(name);
		if (idx < 0 || idx == meIdx) return;
		Seat s = seats.get(idx);
		if (!s.active) return;
		recordAgainst(s);
		s.active = false;
		setMessage(s.name + " left the table");
		switch (phase) {
			case BETTING -> checkAllBet();
			case REVEAL -> maybeDeal();
			case PLAYING -> {
				for (Hand h : s.hands) h.done = true;
				if (turnSeat == idx) advance(MinigamesClient.now());
			}
			default -> {
			}
		}
		if (phase == Phase.BETTING) checkTableOver();
	}

	/** I'm leaving the table: my standing against everyone still at it goes on the scoreboard. */
	public void onLocalLeave() {
		recordAll();
	}

	/** Solo: starts over, with my wallet (topped up when broke) or a fresh 1000 practice chips. */
	public void newTable() {
		if (!solo() || phase != Phase.OVER) return;
		Seat me = mySeat();
		dev.minigames.ChipWallet w = MinigamesClient.state().wallet();
		if (wallet && w.known()) {
			// the relay tops a broke wallet up when asked; do the same here so the table can start now
			me.chips = w.chips() >= MIN_BET ? w.chips() : w.refill();
			if (w.chips() < MIN_BET) w.request();
		} else {
			wallet = false;
			me.chips = START_CHIPS;
		}
		me.hands.clear();
		dealt = false;
		dealer.cards.clear();
		dealer.times.clear();
		refillShoe();
		round++;
		startBetting();
	}

	// ----- scoreboard -----

	private void recordAll() {
		for (Seat s : seats) {
			if (s.active) recordAgainst(s);
		}
	}

	/** Win against a player I finished above in chips, loss against one above me; once per player. */
	private void recordAgainst(Seat s) {
		Seat me = mySeat();
		if (me == null || s == me || s.recorded || solo() || !me.active) return;
		s.recorded = true;
		int mine = worth(me), theirs = worth(s);
		recordStat(s.name, mine > theirs ? Stats.Result.WIN : mine < theirs ? Stats.Result.LOSS : Stats.Result.DRAW);
	}

	// ----- helpers -----

	private void setPhase(Phase p) {
		phase = p;
		phaseAt = MinigamesClient.now();
	}

	private void setMessage(String m) {
		message = m;
		messageAt = MinigamesClient.now();
	}

	private int indexOf(String name) {
		for (int i = 0; i < seats.size(); i++) {
			if (seats.get(i).name.equalsIgnoreCase(name)) return i;
		}
		return -1;
	}

	private JsonObject data(String type) {
		JsonObject d = new JsonObject();
		d.addProperty("type", type);
		d.addProperty("round", round);
		return d;
	}

	private static String str(JsonObject o, String key) {
		return o.has(key) && !o.get(key).isJsonNull() ? o.get(key).getAsString() : "";
	}

	private static int intOf(JsonObject o, String key) {
		try {
			return o.has(key) ? o.get(key).getAsInt() : -1;
		} catch (RuntimeException e) {
			return -1;
		}
	}

	private static String randomHex() {
		byte[] b = new byte[16];
		RANDOM.nextBytes(b);
		return HexFormat.of().formatHex(b);
	}

	private static byte[] sha256(String s) {
		try {
			return MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8));
		} catch (NoSuchAlgorithmException e) {
			throw new IllegalStateException(e);
		}
	}
}
