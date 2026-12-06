package dev.minigames.game;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.function.Predicate;

/**
 * Wordweave's rules: board, bonus squares, tile set, the shared bag, move checking and scoring.
 * Pure Java (no Minecraft classes) so it can be tested on its own.
 */
public final class WordweaveRules {
	public static final int SIZE = 13;
	public static final int CENTER = (SIZE / 2) * SIZE + SIZE / 2;
	public static final int RACK = 7;
	public static final int WEAVE_BONUS = 40;
	public static final char BLANK = '?';
	public static final int MAX_SCORELESS = 6;

	public enum Bonus { NONE, DL, TL, DW, TW }

	// ----- tile set: letter, count, value (our own table, about 90 tiles) -----

	private static final String LETTERS = "ABCDEFGHIJKLMNOPQRSTUVWXYZ";
	private static final int[] COUNTS = {8, 2, 2, 3, 11, 2, 2, 2, 7, 1, 1, 4, 2, 5, 7, 2, 1, 6, 4, 6, 3, 1, 2, 1, 2, 1};
	private static final int[] VALUES = {1, 4, 3, 2, 1, 4, 3, 3, 1, 9, 6, 2, 3, 1, 1, 3, 10, 1, 1, 1, 2, 5, 4, 8, 4, 9};
	public static final int BLANKS = 2;

	private static final Bonus[] BONUS = new Bonus[SIZE * SIZE];

	static {
		java.util.Arrays.fill(BONUS, Bonus.NONE);
		// Diamond rings around the centre, symmetric under rotation and reflection.
		mirror(6, 0, Bonus.TW);                 // 4: middle of each edge
		mirror(4, 0, Bonus.DW);                 // 4 ┐ the |dx|+|dy| = 4 diamond
		mirror(3, 1, Bonus.DW);                 // 8 ┘
		mirror(4, 2, Bonus.TL);                 // 8: |dx|+|dy| = 6
		mirror(1, 1, Bonus.DL);                 // 4: around the star
		mirror(2, 0, Bonus.DL);                 // 4
		mirror(6, 3, Bonus.DL);                 // 8: along the edges
		mirror(5, 5, Bonus.DL);                 // 4: near the corners
	}

	/** Sets a bonus at (dx,dy) from the centre and every rotation/reflection of it. */
	private static void mirror(int dx, int dy, Bonus b) {
		int c = SIZE / 2;
		int[][] pts = {{dx, dy}, {dy, dx}};
		for (int[] p : pts) {
			for (int sx = -1; sx <= 1; sx += 2) {
				for (int sy = -1; sy <= 1; sy += 2) {
					BONUS[(c + p[1] * sy) * SIZE + (c + p[0] * sx)] = b;
				}
			}
		}
	}

	public static Bonus bonus(int cell) {
		return BONUS[cell];
	}

	public static int value(char letter) {
		int i = LETTERS.indexOf(Character.toUpperCase(letter));
		return i < 0 ? 0 : VALUES[i];
	}

	/** All tiles in a fixed order, before shuffling. */
	public static List<Character> fullBag() {
		List<Character> bag = new ArrayList<>();
		for (int i = 0; i < LETTERS.length(); i++) {
			for (int k = 0; k < COUNTS[i]; k++) bag.add(LETTERS.charAt(i));
		}
		for (int k = 0; k < BLANKS; k++) bag.add(BLANK);
		return bag;
	}

	// ----- the shared bag -----

	/** A bag both players shuffle identically from the same seed. */
	public static final class Bag {
		private final List<Character> tiles;
		private final Random random;

		public Bag(byte[] seed) {
			long s = 0;
			for (int i = 0; i < 8; i++) s = (s << 8) | (seed[i] & 0xFF);
			random = new Random(s);
			tiles = fullBag();
			Collections.shuffle(tiles, random);
		}

		public int size() {
			return tiles.size();
		}

		/** Draws up to n tiles from the front. */
		public List<Character> draw(int n) {
			List<Character> out = new ArrayList<>();
			while (n-- > 0 && !tiles.isEmpty()) out.add(tiles.remove(0));
			return out;
		}

		/** Puts tiles back and reshuffles (with the shared random, so both sides stay identical). */
		public void putBack(List<Character> returned) {
			tiles.addAll(returned);
			Collections.shuffle(tiles, random);
		}
	}

	/** Combines both players' seeds, starter first, into the bag seed. */
	public static byte[] combineSeeds(String starterSeed, String otherSeed) {
		return sha256(starterSeed + ":" + otherSeed);
	}

	/** Seeds from every player, in turn order starting with the round's starter. */
	public static byte[] combineSeeds(List<String> seeds) {
		return sha256(String.join(":", seeds));
	}

	/** Turns of no score in a row that end the game: three full rounds of the table. */
	public static int maxScoreless(int players) {
		return 3 * Math.max(2, players);
	}

	public static byte[] sha256(String s) {
		try {
			return MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8));
		} catch (NoSuchAlgorithmException e) {
			throw new IllegalStateException(e);
		}
	}

	// ----- moves -----

	/** One tile being placed: cell index, the letter it shows (A-Z) and whether it's a blank. */
	public record Placed(int cell, char letter, boolean blank) {
	}

	/** A word a move forms, with its score and whether the dictionary knows it. */
	public record Word(String text, int score, boolean valid, List<Integer> cells) {
	}

	/** The outcome of checking a move. error is empty when the placement itself is fine. */
	public record Result(String error, List<Word> words, int score) {
		public boolean ok() {
			return error.isEmpty() && !words.isEmpty() && words.stream().allMatch(Word::valid);
		}

		public List<String> invalidWords() {
			List<String> out = new ArrayList<>();
			for (Word w : words) {
				if (!w.valid()) out.add(w.text());
			}
			return out;
		}
	}

	/**
	 * Checks a placement on a board (letters, 0 = empty) and scores it.
	 * board[] holds the existing letters; blanks[] marks existing tiles that are blanks.
	 */
	public static Result evaluate(char[] board, boolean[] blanks, List<Placed> placed, Predicate<String> dictionary) {
		if (placed.isEmpty()) return new Result("Place some tiles", List.of(), 0);
		Set<Integer> cells = new HashSet<>();
		for (Placed p : placed) {
			if (p.cell() < 0 || p.cell() >= SIZE * SIZE) return new Result("Off the board", List.of(), 0);
			if (board[p.cell()] != 0) return new Result("Square already taken", List.of(), 0);
			if (!cells.add(p.cell())) return new Result("Two tiles on one square", List.of(), 0);
			if (p.letter() < 'A' || p.letter() > 'Z') return new Result("Bad letter", List.of(), 0);
		}
		boolean empty = true;
		for (char c : board) {
			if (c != 0) {
				empty = false;
				break;
			}
		}

		int row0 = placed.get(0).cell() / SIZE, col0 = placed.get(0).cell() % SIZE;
		boolean sameRow = true, sameCol = true;
		for (Placed p : placed) {
			if (p.cell() / SIZE != row0) sameRow = false;
			if (p.cell() % SIZE != col0) sameCol = false;
		}
		if (!sameRow && !sameCol) return new Result("Tiles must be in one row or column", List.of(), 0);

		// the board as it would be after this move
		char[] after = board.clone();
		boolean[] newTile = new boolean[SIZE * SIZE];
		boolean[] blankAfter = blanks.clone();
		for (Placed p : placed) {
			after[p.cell()] = p.letter();
			newTile[p.cell()] = true;
			blankAfter[p.cell()] = p.blank();
		}

		// no gaps between the first and last new tile
		boolean horizontal = placed.size() > 1 ? sameRow : true;
		if (placed.size() > 1) {
			int min = Integer.MAX_VALUE, max = Integer.MIN_VALUE;
			for (Placed p : placed) {
				int k = horizontal ? p.cell() % SIZE : p.cell() / SIZE;
				min = Math.min(min, k);
				max = Math.max(max, k);
			}
			for (int k = min; k <= max; k++) {
				int cell = horizontal ? row0 * SIZE + k : k * SIZE + col0;
				if (after[cell] == 0) return new Result("Tiles must be connected, no gaps", List.of(), 0);
			}
		}

		if (empty) {
			if (!cells.contains(CENTER)) return new Result("The first word must cover the star", List.of(), 0);
			if (placed.size() < 2) return new Result("Words need at least two letters", List.of(), 0);
		} else {
			boolean touches = false;
			for (Placed p : placed) {
				int c = p.cell(), r = c / SIZE, k = c % SIZE;
				if ((r > 0 && board[c - SIZE] != 0) || (r < SIZE - 1 && board[c + SIZE] != 0)
						|| (k > 0 && board[c - 1] != 0) || (k < SIZE - 1 && board[c + 1] != 0)) {
					touches = true;
					break;
				}
			}
			if (!touches) return new Result("Must connect to tiles on the board", List.of(), 0);
		}

		// collect every word of two or more letters that includes a new tile
		List<Word> words = new ArrayList<>();
		Set<String> seen = new HashSet<>();
		for (Placed p : placed) {
			for (boolean h : new boolean[] {true, false}) {
				List<Integer> run = runThrough(after, p.cell(), h);
				if (run.size() < 2) continue;
				String key = (h ? "h" : "v") + run.get(0);
				if (!seen.add(key)) continue;
				words.add(scoreWord(after, blankAfter, newTile, run, dictionary));
			}
		}
		if (words.isEmpty()) return new Result("Words need at least two letters", List.of(), 0);

		int total = 0;
		for (Word w : words) total += w.score();
		if (placed.size() == RACK) total += WEAVE_BONUS;
		return new Result("", words, total);
	}

	/** The cells of the full horizontal/vertical run of letters through a cell. */
	private static List<Integer> runThrough(char[] b, int cell, boolean horizontal) {
		int r = cell / SIZE, c = cell % SIZE;
		int step = horizontal ? 1 : SIZE;
		int start = cell;
		while (true) {
			int pr = (start - step) / SIZE, pc = (start - step) % SIZE;
			boolean inLine = horizontal ? (start % SIZE) > 0 && pr == r : (start / SIZE) > 0 && pc == c;
			if (!inLine || b[start - step] == 0) break;
			start -= step;
		}
		List<Integer> run = new ArrayList<>();
		int cur = start;
		while (cur >= 0 && cur < SIZE * SIZE && b[cur] != 0 && (horizontal ? cur / SIZE == r : cur % SIZE == c)) {
			run.add(cur);
			cur += step;
		}
		return run;
	}

	private static Word scoreWord(char[] b, boolean[] blanks, boolean[] newTile, List<Integer> run, Predicate<String> dict) {
		StringBuilder text = new StringBuilder();
		int sum = 0, mult = 1;
		for (int cell : run) {
			char ch = b[cell];
			text.append(ch);
			int v = blanks[cell] ? 0 : value(ch);
			if (newTile[cell]) {
				Bonus bonus = cell == CENTER ? Bonus.DW : BONUS[cell];
				switch (bonus) {
					case DL -> v *= 2;
					case TL -> v *= 3;
					case DW -> mult *= 2;
					case TW -> mult *= 3;
					default -> {
					}
				}
			}
			sum += v;
		}
		String word = text.toString();
		return new Word(word, sum * mult, dict.test(word), run);
	}

	/** Total value of the tiles on a rack (blanks are worth 0). */
	public static int rackValue(List<Character> rack) {
		int sum = 0;
		for (char c : rack) sum += c == BLANK ? 0 : value(c);
		return sum;
	}

	private WordweaveRules() {
	}
}
