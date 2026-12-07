package dev.minigames.game;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;

/**
 * Colorburst's cards and rules, with no Minecraft or network code so they can be tested on their own.
 * Every client builds a {@link Table} from the same seed and applies the same moves in the same
 * order, so all of them always agree on every hand and pile.
 *
 * <p>The deck has 108 cards: in each of the four colours one 0, two each of 1 to 9, and two each of
 * Skip, Reverse and +2; plus four Wild and four Wild +4 cards. A card is its index in that deck.
 */
public final class ColorburstRules {
	public static final int COLORS = 4, HAND = 7;
	/** Colour of a wild card (it takes a colour when played). */
	public static final int WILD_COLOR = 4;
	/** Card values: 0..9 are numbers. */
	public static final int SKIP = 10, REVERSE = 11, DRAW2 = 12, WILD = 13, WILD4 = 14;
	public static final String[] COLOR_NAMES = {"Coral", "Amber", "Mint", "Sky"};

	private static final int[] DECK_COLOR, DECK_VALUE;

	static {
		List<int[]> deck = new ArrayList<>();
		for (int c = 0; c < COLORS; c++) {
			deck.add(new int[] {c, 0});
			for (int v = 1; v <= DRAW2; v++) {
				deck.add(new int[] {c, v});
				deck.add(new int[] {c, v});
			}
		}
		for (int i = 0; i < 4; i++) deck.add(new int[] {WILD_COLOR, WILD});
		for (int i = 0; i < 4; i++) deck.add(new int[] {WILD_COLOR, WILD4});
		DECK_COLOR = new int[deck.size()];
		DECK_VALUE = new int[deck.size()];
		for (int i = 0; i < deck.size(); i++) {
			DECK_COLOR[i] = deck.get(i)[0];
			DECK_VALUE[i] = deck.get(i)[1];
		}
	}

	private ColorburstRules() {
	}

	public static int deckSize() {
		return DECK_COLOR.length;
	}

	public static boolean valid(int card) {
		return card >= 0 && card < DECK_COLOR.length;
	}

	public static int color(int card) {
		return DECK_COLOR[card];
	}

	public static int value(int card) {
		return DECK_VALUE[card];
	}

	public static boolean isWild(int card) {
		return DECK_COLOR[card] == WILD_COLOR;
	}

	/** How many cards this card makes the next player draw (0 for most). */
	public static int drawAmount(int card) {
		int v = value(card);
		return v == DRAW2 ? 2 : v == WILD4 ? 4 : 0;
	}

	/** Short label: "7", "Skip", "Reverse", "+2", "Wild", "+4". */
	public static String label(int card) {
		int v = value(card);
		return switch (v) {
			case SKIP -> "Skip";
			case REVERSE -> "Reverse";
			case DRAW2 -> "+2";
			case WILD -> "Wild";
			case WILD4 -> "+4";
			default -> String.valueOf(v);
		};
	}

	/** A card's name for messages: "Coral 7", "Sky Skip", "Wild +4". */
	public static String name(int card) {
		if (value(card) == WILD4) return "Wild +4";
		if (isWild(card)) return "Wild";
		return COLOR_NAMES[color(card)] + " " + label(card);
	}

	/** The seed of a deal as a long, from the first 8 bytes of a hash. */
	public static long seedOf(byte[] hash) {
		long s = 0;
		for (int i = 0; i < 8; i++) s = (s << 8) | (hash[i] & 0xFF);
		return s;
	}

	/** What a move did, for the screen's "last move" line. */
	public enum Move { NONE, PLAY, DRAW, PASS, TAKE, LEAVE }

	/** One game: hands, piles and whose turn it is. */
	public static final class Table {
		private final int n;
		private final boolean stacking;
		private final Random random;
		private final List<List<Integer>> hands = new ArrayList<>();
		private final boolean[] active, called;
		private final List<Integer> drawPile = new ArrayList<>();
		private final List<Integer> discard = new ArrayList<>();
		private int color;
		private int direction = 1;
		private int turn;
		private int pending;
		private int drawn = -1;
		private int uncalled = -1;
		private int winner = -1;
		// the last move, for the screen
		private Move lastMove = Move.NONE;
		private int lastSeat = -1, lastCard = -1, lastDrew, caught = -1, skipped = -1, victim = -1, victimDrew;
		private boolean reshuffled;

		/**
		 * Shuffles and deals. order: the seats dealt in, first player first; active: who is still at
		 * the table (seats in order that have already left are dealt a hand that goes out of play, so
		 * every client deals the same way).
		 */
		public Table(int seats, long seed, boolean stacking, int[] order, boolean[] active) {
			this.n = seats;
			this.stacking = stacking;
			this.random = new Random(seed);
			this.active = new boolean[seats];
			this.called = new boolean[seats];
			for (int i = 0; i < seats; i++) hands.add(new ArrayList<>());
			for (int c = 0; c < deckSize(); c++) drawPile.add(c);
			Collections.shuffle(drawPile, random);
			for (int k = 0; k < HAND; k++) {
				for (int s : order) hands.get(s).add(pop());
			}
			for (int s : order) this.active[s] = active[s];
			for (int s = 0; s < seats; s++) {
				if (!this.active[s]) hands.get(s).clear();
			}
			// the first card turned up is always a number: anything else goes under the pile
			int top;
			while (true) {
				top = pop();
				if (value(top) <= 9) break;
				drawPile.add(0, top);
			}
			discard.add(top);
			color = ColorburstRules.color(top);
			turn = order.length == 0 ? 0 : order[0];
			if (!this.active[turn]) turn = nextActive(turn);
		}

		// ----- reading -----

		public int seats() {
			return n;
		}

		public boolean stacking() {
			return stacking;
		}

		public List<Integer> hand(int seat) {
			return Collections.unmodifiableList(hands.get(seat));
		}

		public boolean active(int seat) {
			return active[seat];
		}

		/** Said "Last card!" and has one card. */
		public boolean called(int seat) {
			return called[seat];
		}

		/** The seat sitting on one card without having said "Last card!", or -1. */
		public int uncalled() {
			return uncalled;
		}

		public int top() {
			return discard.get(discard.size() - 1);
		}

		public List<Integer> discard() {
			return Collections.unmodifiableList(discard);
		}

		/** The colour to match (a wild's chosen colour). */
		public int color() {
			return color;
		}

		public int direction() {
			return direction;
		}

		public int turn() {
			return turn;
		}

		/** Cards the player to move must take unless they stack (stacking only). */
		public int pending() {
			return pending;
		}

		/** The card the player to move just drew (they may play only that one, or pass), or -1. */
		public int drawn() {
			return drawn;
		}

		public int drawPileSize() {
			return drawPile.size();
		}

		public int winner() {
			return winner;
		}

		public boolean over() {
			return winner >= 0;
		}

		public int activeCount() {
			int k = 0;
			for (boolean a : active) {
				if (a) k++;
			}
			return k;
		}

		public Move lastMove() {
			return lastMove;
		}

		public int lastSeat() {
			return lastSeat;
		}

		public int lastCard() {
			return lastCard;
		}

		/** Cards drawn by the last move's player (a draw or a take). */
		public int lastDrew() {
			return lastDrew;
		}

		/** The seat caught on one card without saying "Last card!" by the last move (it drew 2), or -1. */
		public int caught() {
			return caught;
		}

		/** The seat whose turn the last move skipped, or -1. */
		public int skipped() {
			return skipped;
		}

		/** Without stacking: the seat that had to draw from a +2 or +4, and how many, or -1. */
		public int victim() {
			return victim;
		}

		public int victimDrew() {
			return victimDrew;
		}

		/** True if the last move had to reshuffle the discard pile into a new draw pile. */
		public boolean reshuffled() {
			return reshuffled;
		}

		// ----- what's legal -----

		public boolean canPlay(int seat, int card) {
			if (over() || seat != turn || !active[seat] || !valid(card) || !hands.get(seat).contains(card)) return false;
			if (drawn >= 0 && card != drawn) return false;
			int top = top();
			if (pending > 0) {
				// stacking: +2 answers +2, +4 answers either
				if (value(card) == WILD4) return true;
				return value(card) == DRAW2 && value(top) == DRAW2;
			}
			if (isWild(card)) return true;
			return ColorburstRules.color(card) == color || value(card) == value(top);
		}

		/** True if the seat holds any card it could play now. */
		public boolean hasPlay(int seat) {
			for (int c : hands.get(seat)) {
				if (canPlay(seat, c)) return true;
			}
			return false;
		}

		/** Draw one card instead of playing (once per turn, not while a stack is waiting). */
		public boolean canDraw(int seat) {
			return !over() && seat == turn && active[seat] && pending == 0 && drawn < 0;
		}

		/** After drawing a card that could be played, keep it and end the turn. */
		public boolean canPass(int seat) {
			return !over() && seat == turn && active[seat] && drawn >= 0;
		}

		/** Stacking: take the waiting cards instead of stacking. */
		public boolean canTake(int seat) {
			return !over() && seat == turn && active[seat] && pending > 0;
		}

		// ----- moves (check legality first) -----

		/** Plays a card; chosen is the colour for a wild. call: said "Last card!" with this play. */
		public void play(int seat, int card, int chosen, boolean call) {
			startMove(Move.PLAY, seat);
			lastCard = card;
			List<Integer> hand = hands.get(seat);
			hand.remove(Integer.valueOf(card));
			discard.add(card);
			color = isWild(card) ? Math.max(0, Math.min(COLORS - 1, chosen)) : ColorburstRules.color(card);
			drawn = -1;
			if (hand.size() == 1) {
				called[seat] = call;
				if (!call) uncalled = seat;
			}
			if (hand.isEmpty()) {
				winner = seat;
				endMove();
				return;
			}
			int v = value(card);
			int amount = drawAmount(card);
			if (v == SKIP || (v == REVERSE && activeCount() == 2)) {
				// a Reverse between two players works like a Skip
				skipped = nextActive(seat);
				turn = nextActive(skipped);
			} else if (v == REVERSE) {
				direction = -direction;
				turn = nextActive(seat);
			} else if (amount > 0 && stacking) {
				pending += amount;
				turn = nextActive(seat);
			} else if (amount > 0) {
				victim = nextActive(seat);
				victimDrew = give(victim, amount);
				skipped = victim;
				turn = nextActive(victim);
			} else {
				turn = nextActive(seat);
			}
			endMove();
		}

		/** Draws one card. If it can't be played the turn passes straight away. */
		public void draw(int seat) {
			startMove(Move.DRAW, seat);
			int c = pop();
			if (c < 0) {
				// nothing left anywhere to draw: the turn just passes
				lastDrew = 0;
				turn = nextActive(seat);
				endMove();
				return;
			}
			hands.get(seat).add(c);
			lastDrew = 1;
			drawn = c;
			if (!canPlay(seat, c)) {
				drawn = -1;
				turn = nextActive(seat);
			}
			endMove();
		}

		/** Keeps the card just drawn and ends the turn. */
		public void pass(int seat) {
			startMove(Move.PASS, seat);
			drawn = -1;
			turn = nextActive(seat);
			endMove();
		}

		/** Takes every card waiting in the stack; the turn passes. */
		public void take(int seat) {
			startMove(Move.TAKE, seat);
			lastDrew = give(seat, pending);
			pending = 0;
			turn = nextActive(seat);
			endMove();
		}

		/** A player left: their cards go out of play and the game goes on without them. */
		public void leave(int seat) {
			if (!active[seat]) return;
			active[seat] = false;
			hands.get(seat).clear();
			called[seat] = false;
			if (uncalled == seat) uncalled = -1;
			if (over()) return;
			if (turn == seat) {
				pending = 0;
				drawn = -1;
				turn = nextActive(seat);
			}
			lastMove = Move.LEAVE;
			lastSeat = seat;
			lastCard = -1;
			lastDrew = 0;
			caught = skipped = victim = -1;
		}

		// ----- helpers -----

		/** Any move by someone other than the player on one card who didn't say it catches them: they draw 2. */
		private void startMove(Move m, int seat) {
			lastMove = m;
			lastSeat = seat;
			lastCard = -1;
			lastDrew = 0;
			caught = skipped = victim = -1;
			victimDrew = 0;
			reshuffled = false;
			if (uncalled >= 0 && uncalled != seat) {
				int who = uncalled;
				uncalled = -1;
				if (active[who] && hands.get(who).size() == 1) {
					give(who, 2);
					caught = who;
				}
			}
		}

		private void endMove() {
			for (int s = 0; s < n; s++) {
				if (hands.get(s).size() != 1) called[s] = false;
			}
			if (uncalled >= 0 && (hands.get(uncalled).size() != 1 || !active[uncalled])) uncalled = -1;
		}

		/** Deals up to k cards to a seat; returns how many it got. */
		private int give(int seat, int k) {
			int got = 0;
			for (int i = 0; i < k; i++) {
				int c = pop();
				if (c < 0) break;
				hands.get(seat).add(c);
				got++;
			}
			return got;
		}

		/** Takes the top of the draw pile, reshuffling the discards (all but the top) into it when it's empty. -1 when there's nothing at all. */
		private int pop() {
			if (drawPile.isEmpty() && discard.size() > 1) {
				int top = discard.remove(discard.size() - 1);
				drawPile.addAll(discard);
				discard.clear();
				discard.add(top);
				Collections.shuffle(drawPile, random);
				reshuffled = true;
			}
			return drawPile.isEmpty() ? -1 : drawPile.remove(drawPile.size() - 1);
		}

		/** The next seat still playing after seat, in the current direction. */
		public int nextActive(int seat) {
			for (int k = 1; k <= n; k++) {
				int i = Math.floorMod(seat + k * direction, n);
				if (active[i]) return i;
			}
			return seat;
		}
	}
}
