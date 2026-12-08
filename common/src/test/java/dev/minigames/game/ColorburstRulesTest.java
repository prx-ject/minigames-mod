package dev.minigames.game;

import static dev.minigames.game.ColorburstRules.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * Headless checks of Colorburst's deck and rules (no Minecraft needed). Run with
 * {@code gradlew colorburstTest}.
 */
public final class ColorburstRulesTest {
	private static int fails;

	private static void check(boolean ok, String what) {
		System.out.println((ok ? "PASS  " : "FAIL  ") + what);
		if (!ok) fails++;
	}

	private static Table table(long seed, int players, boolean stacking) {
		int[] order = new int[players];
		boolean[] active = new boolean[players];
		for (int i = 0; i < players; i++) {
			order[i] = i;
			active[i] = true;
		}
		return new Table(players, seed, stacking, order, active);
	}

	/** Finds a card in the deck with this colour and value (and not already in a hand or pile, if given a table). */
	private static int find(int color, int value) {
		for (int c = 0; c < deckSize(); c++) {
			if (ColorburstRules.color(c) == color && ColorburstRules.value(c) == value) return c;
		}
		return -1;
	}

	public static void main(String[] args) {
		// 1. the deck
		int[] perValue = new int[15];
		int[] perColor = new int[5];
		for (int c = 0; c < deckSize(); c++) {
			perValue[value(c)]++;
			perColor[color(c)]++;
		}
		check(deckSize() == 108, "108 cards");
		check(perValue[0] == 4 && perValue[5] == 8 && perValue[SKIP] == 8 && perValue[REVERSE] == 8 && perValue[DRAW2] == 8
				&& perValue[WILD] == 4 && perValue[WILD4] == 4, "one 0 and two of 1-9, Skip, Reverse, +2 per colour; 4 Wild, 4 Wild +4");
		check(perColor[0] == 25 && perColor[1] == 25 && perColor[2] == 25 && perColor[3] == 25 && perColor[WILD_COLOR] == 8, "25 cards per colour, 8 wilds");

		// 2. dealing: same seed, same game; 7 each, the first card is a number, nothing lost or doubled
		Table a = table(99, 4, false), b = table(99, 4, false);
		boolean same = a.top() == b.top();
		for (int s = 0; s < 4; s++) same &= a.hand(s).equals(b.hand(s));
		check(same, "the same seed deals the same hands on every client");
		boolean seven = true;
		for (int s = 0; s < 4; s++) seven &= a.hand(s).size() == HAND;
		check(seven && a.drawPileSize() == 108 - 28 - 1, "7 cards each, one turned up, the rest in the draw pile");
		boolean numbers = true;
		for (long seed = 0; seed < 300; seed++) numbers &= value(table(seed, 3, false).top()) <= 9;
		check(numbers, "the first card turned up is always a number (300 deals)");
		check(table(1, 4, false).top() != table(2, 4, false).top() || !table(1, 4, false).hand(0).equals(table(2, 4, false).hand(0)),
				"different seeds deal differently");

		// 3. a random legal game to the end, checking that cards are never created or lost
		boolean conserved = true, ended = true;
		Random r = new Random(5);
		int finished = 0;
		for (long seed = 0; seed < 200; seed++) {
			Table t = table(seed, 2 + (int) (seed % 3), seed % 2 == 0);
			int moves = 0;
			while (!t.over() && moves++ < 3000) {
				randomMove(t, r);
				conserved &= total(t) == 108;
			}
			ended &= t.over();
			if (t.over()) finished++;
		}
		check(conserved, "200 random games: every card is always in exactly one place");
		check(ended, "200 random games all end with a winner (" + finished + ")");

		// 4. matching
		Table t = table(7, 3, false);
		int seat = t.turn();
		int top = t.top();
		boolean legal = true;
		for (int c : t.hand(seat)) {
			boolean expect = isWild(c) || ColorburstRules.color(c) == t.color() || value(c) == value(top);
			legal &= t.canPlay(seat, c) == expect;
		}
		check(legal, "a card can be played when its colour or number/symbol matches, or it's a wild");
		int notMine = -1;
		for (int c = 0; c < deckSize(); c++) {
			if (!t.hand(seat).contains(c)) {
				notMine = c;
				break;
			}
		}
		check(!t.canPlay(seat, notMine), "a card that isn't in your hand can't be played");
		check(!t.canPlay(t.nextActive(seat), t.hand(t.nextActive(seat)).get(0)) && !t.canDraw(t.nextActive(seat)), "nobody can move out of turn");

		// 5. scripted rules on a known table
		Scripted s3 = new Scripted(3, false, 0, 3);
		int coral5 = s3.give(0, 0, 5), coralSkip = s3.give(0, 0, SKIP);
		Table x = s3.t;
		x.play(0, coralSkip, 0, false);
		check(x.turn() == 2 && x.skipped() == 1, "Skip jumps over the next player");
		Scripted rv = new Scripted(3, false, 0, 3);
		int rev = rv.give(0, 0, REVERSE);
		rv.t.play(0, rev, 0, false);
		check(rv.t.turn() == 2 && rv.t.direction() == -1, "Reverse turns the order around with 3 players");
		Scripted rv2 = new Scripted(2, false, 0, 3);
		int rev2 = rv2.give(0, 0, REVERSE);
		rv2.t.play(0, rev2, 0, false);
		check(rv2.t.turn() == 0 && rv2.t.skipped() == 1, "Reverse with 2 players acts like a Skip");
		Scripted d2 = new Scripted(3, false, 0, 3);
		int plus2 = d2.give(0, 0, DRAW2);
		int before = d2.t.hand(1).size();
		d2.t.play(0, plus2, 0, false);
		check(d2.t.hand(1).size() == before + 2 && d2.t.turn() == 2, "+2 without stacking: the next player draws 2 and is skipped");
		Scripted w = new Scripted(3, false, 1, 3);
		int wild = w.give(0, WILD_COLOR, WILD);
		w.t.play(0, wild, 3, false);
		check(w.t.color() == 3 && w.t.turn() == 1, "a wild sets the chosen colour");
		Scripted w4 = new Scripted(3, false, 1, 3);
		int wild4 = w4.give(0, WILD_COLOR, WILD4);
		int b4 = w4.t.hand(1).size();
		w4.t.play(0, wild4, 2, false);
		check(w4.t.color() == 2 && w4.t.hand(1).size() == b4 + 4 && w4.t.turn() == 2, "Wild +4: colour picked, next draws 4 and is skipped");

		// 6. stacking
		Scripted st = new Scripted(3, true, 0, 3);
		int p2a = st.give(0, 0, DRAW2), p2b = st.give(1, 2, DRAW2), p4 = st.give(2, WILD_COLOR, WILD4);
		st.give(0, 1, 9); // keep hands above one card
		st.t.play(0, p2a, 0, false);
		check(st.t.pending() == 2 && st.t.turn() == 1 && !st.t.canDraw(1) && st.t.canTake(1), "stacking: +2 waits on the next player");
		int notStack = -1;
		for (int c : st.t.hand(1)) {
			if (value(c) != DRAW2 && value(c) != WILD4) notStack = c;
		}
		check(notStack < 0 || !st.t.canPlay(1, notStack), "only a +2 or +4 can answer a +2");
		st.t.play(1, p2b, 0, false);
		check(st.t.pending() == 4 && st.t.turn() == 2, "a +2 on a +2 passes 4 on");
		st.t.play(2, p4, 1, false);
		check(st.t.pending() == 8 && st.t.turn() == 0, "a +4 on top passes 8 on");
		int p2c = st.give(0, 1, DRAW2);
		check(!st.t.canPlay(0, p2c), "a +2 can't answer a +4");
		int h0 = st.t.hand(0).size();
		st.t.take(0);
		check(st.t.hand(0).size() == h0 + 8 && st.t.pending() == 0 && st.t.turn() == 1, "taking draws the whole stack and ends the turn");

		// 7. drawing
		Scripted dr = new Scripted(2, false, 0, 3);
		dr.give(0, 1, 9);
		dr.stackDrawPile(find(2, 4)); // a mint 4: doesn't fit a coral 3
		dr.t.draw(0);
		check(dr.t.turn() == 1 && dr.t.drawn() < 0, "a drawn card that doesn't fit: the turn passes");
		Scripted dr2 = new Scripted(2, false, 0, 3);
		int keep = dr2.give(0, 1, 9);
		int fits = find(0, 7);
		dr2.stackDrawPile(fits);
		dr2.t.draw(0);
		check(dr2.t.turn() == 0 && dr2.t.drawn() == fits && dr2.t.canPass(0) && !dr2.t.canDraw(0), "a drawn card that fits can be played or kept");
		check(!dr2.t.canPlay(0, keep) && dr2.t.canPlay(0, fits), "after drawing, only the drawn card can be played");
		dr2.t.pass(0);
		check(dr2.t.turn() == 1, "passing ends the turn");

		// 8. "Last card!"
		Scripted lc = new Scripted(3, false, 0, 3);
		int l1 = lc.give(0, 0, 4);
		lc.give(0, 1, 9);
		lc.trim(0, 2);
		lc.t.play(0, l1, 0, false);
		check(lc.t.uncalled() == 0, "down to one card without saying it");
		int hb = lc.t.hand(0).size();
		lc.t.draw(1);
		check(lc.t.hand(0).size() == hb + 2 && lc.t.caught() == 0, "the next player's move catches them: they draw 2");
		Scripted lc2 = new Scripted(3, false, 0, 3);
		int l2 = lc2.give(0, 0, 4);
		lc2.give(0, 1, 9);
		lc2.trim(0, 2);
		lc2.t.play(0, l2, 0, true);
		lc2.t.draw(1);
		check(lc2.t.hand(0).size() == 1 && lc2.t.called(0) && lc2.t.caught() < 0, "saying \"Last card!\" with the play is safe");

		// 9. going out wins
		Scripted win = new Scripted(3, false, 0, 3);
		int last = win.give(0, 0, 8);
		win.trim(0, 1);
		win.t.play(0, last, 0, false);
		check(win.t.over() && win.t.winner() == 0, "the first to empty their hand wins");

		// 10. leaving
		Scripted lv = new Scripted(3, false, 0, 3);
		lv.t.leave(0);
		check(!lv.t.active(0) && lv.t.hand(0).isEmpty() && lv.t.turn() == 1, "a player who leaves on their turn: their cards go and the next one plays");
		lv.t.leave(2);
		check(lv.t.activeCount() == 1 && lv.t.nextActive(1) == 1, "seats that left are skipped");

		System.out.println(fails == 0 ? "ALL PASSED" : fails + " FAILED");
		System.exit(fails == 0 ? 0 : 1);
	}

	private static int total(Table t) {
		int k = t.drawPileSize() + t.discard().size();
		for (int s = 0; s < t.seats(); s++) k += t.hand(s).size();
		return k;
	}

	private static void randomMove(Table t, Random r) {
		int s = t.turn();
		List<Integer> plays = new ArrayList<>();
		for (int c : t.hand(s)) {
			if (t.canPlay(s, c)) plays.add(c);
		}
		if (!plays.isEmpty() && r.nextInt(5) > 0) {
			t.play(s, plays.get(r.nextInt(plays.size())), r.nextInt(COLORS), r.nextBoolean());
		} else if (t.canTake(s)) {
			t.take(s);
		} else if (t.canDraw(s)) {
			t.draw(s);
		} else if (t.canPass(s)) {
			t.pass(s);
		} else {
			t.play(s, plays.get(0), 0, true);
		}
	}


	/**
	 * A real deal rearranged through reflection: every hand is emptied, the given card goes on the
	 * discard pile, and each seat gets 3 number cards that match neither its colour nor its number, so
	 * a test decides exactly what fits by handing out cards with {@link #give}. Seat 0 moves first.
	 */
	private static final class Scripted {
		final Table t;
		private final java.lang.reflect.Field handsF, drawF, discardF, colorF, turnF;

		Scripted(int players, boolean stacking, int topColor, int topValue) {
			t = table(11, players, stacking);
			try {
				handsF = Table.class.getDeclaredField("hands");
				drawF = Table.class.getDeclaredField("drawPile");
				discardF = Table.class.getDeclaredField("discard");
				colorF = Table.class.getDeclaredField("color");
				turnF = Table.class.getDeclaredField("turn");
				for (var f : new java.lang.reflect.Field[] {handsF, drawF, discardF, colorF, turnF}) f.setAccessible(true);
				for (int s = 0; s < players; s++) {
					list(drawF).addAll(hand(s));
					hand(s).clear();
				}
				list(drawF).addAll(list(discardF));
				list(discardF).clear();
				int top = take(c -> ColorburstRules.color(c) == topColor && ColorburstRules.value(c) == topValue);
				list(discardF).add(top);
				colorF.setInt(t, topColor);
				turnF.setInt(t, 0);
				for (int s = 0; s < players; s++) {
					for (int i = 0; i < 3; i++) {
						hand(s).add(take(c -> !isWild(c) && ColorburstRules.value(c) <= 9 && ColorburstRules.color(c) != topColor
								&& ColorburstRules.value(c) != topValue));
					}
				}
			} catch (ReflectiveOperationException e) {
				throw new IllegalStateException(e);
			}
		}

		private int take(java.util.function.IntPredicate want) {
			List<Integer> pile = list(drawF);
			for (int i = pile.size() - 1; i >= 0; i--) {
				if (want.test(pile.get(i))) return pile.remove(i);
			}
			throw new IllegalStateException("no such card left");
		}

		@SuppressWarnings("unchecked")
		private List<Integer> list(java.lang.reflect.Field f) {
			try {
				return (List<Integer>) f.get(t);
			} catch (ReflectiveOperationException e) {
				throw new IllegalStateException(e);
			}
		}

		@SuppressWarnings("unchecked")
		private List<Integer> hand(int seat) {
			try {
				return ((List<List<Integer>>) handsF.get(t)).get(seat);
			} catch (ReflectiveOperationException e) {
				throw new IllegalStateException(e);
			}
		}

		/** Gives the seat a card of this colour and value from the draw pile (it goes at the end of the hand). */
		int give(int seat, int color, int value) {
			int c = take(k -> ColorburstRules.color(k) == color && ColorburstRules.value(k) == value);
			hand(seat).add(c);
			return c;
		}

		/** Leaves only the last {@code keep} cards in a seat's hand (the rest go back to the draw pile). */
		void trim(int seat, int keep) {
			List<Integer> h = hand(seat);
			while (h.size() > keep) list(drawF).add(0, h.remove(0));
		}

		/** Puts this card on top of the draw pile. */
		void stackDrawPile(int card) {
			for (int s = 0; s < t.seats(); s++) hand(s).remove(Integer.valueOf(card));
			list(discardF).remove(Integer.valueOf(card));
			list(drawF).remove(Integer.valueOf(card));
			list(drawF).add(card);
		}
	}
}