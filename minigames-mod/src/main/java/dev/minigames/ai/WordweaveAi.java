package dev.minigames.ai;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Random;
import java.util.Set;

import dev.minigames.game.WordweaveDictionary;
import dev.minigames.game.WordweaveRules;
import dev.minigames.game.WordweaveRules.Placed;

/**
 * Finds Wordweave moves the classic way: for every square next to the tiles on the board (an
 * anchor), build words through it from a letter tree of the word list, keeping only letters that
 * also make words across. Every candidate is then checked and scored by the game's own rules.
 * Easy plays a random lower-scoring word, Medium a good one, Hard the best it finds.
 */
final class WordweaveAi {
	private static final int S = WordweaveRules.SIZE;
	private static final int ALL = (1 << 26) - 1;
	private static final int MAX_CANDIDATES = 40_000;
	private static final long BUDGET_NS = 2_500_000_000L;

	/** Letter tree of the word list: first child / next sibling links. Built once. */
	private static final class Trie {
		byte[] letter = new byte[1 << 16];
		int[] first = new int[1 << 16], next = new int[1 << 16];
		boolean[] end = new boolean[1 << 16];
		int size = 1;

		Trie() {
			first[0] = next[0] = -1;
		}

		int child(int node, int l) {
			for (int c = first[node]; c != -1; c = next[c]) if (letter[c] == l) return c;
			return -1;
		}

		void add(String w) {
			int node = 0;
			for (int i = 0; i < w.length(); i++) {
				int l = w.charAt(i) - 'A';
				if (l < 0 || l >= 26) return;
				int c = child(node, l);
				if (c < 0) {
					if (size == letter.length) grow();
					c = size++;
					letter[c] = (byte) l;
					first[c] = -1;
					next[c] = first[node];
					first[node] = c;
				}
				node = c;
			}
			end[node] = true;
		}

		private void grow() {
			int n = letter.length * 2;
			letter = Arrays.copyOf(letter, n);
			first = Arrays.copyOf(first, n);
			next = Arrays.copyOf(next, n);
			end = Arrays.copyOf(end, n);
		}
	}

	private static volatile Trie trie;

	private static Trie trie() {
		Trie t = trie;
		if (t == null) {
			synchronized (WordweaveAi.class) {
				t = trie;
				if (t == null) {
					t = new Trie();
					for (String w : WordweaveDictionary.words()) if (w.length() <= S) t.add(w);
					trie = t;
				}
			}
		}
		return t;
	}

	// ----- one search -----

	private final Trie t;
	private final Set<String> words;
	private final char[] board;
	private final boolean[] blanks;
	private final int[] rack = new int[27]; // 26 = blank
	private final List<List<Placed>> found = new ArrayList<>();
	private final long deadline = System.nanoTime() + BUDGET_NS;
	private boolean horizontal;
	private int line;
	private int[] cross;

	private WordweaveAi(char[] board, boolean[] blanks, List<Character> rackTiles) {
		this.t = trie();
		this.words = WordweaveDictionary.words();
		this.board = board;
		this.blanks = blanks;
		for (char c : rackTiles) {
			if (c == WordweaveRules.BLANK) rack[26]++;
			else if (c >= 'A' && c <= 'Z') rack[c - 'A']++;
		}
	}

	/** The move to play, or null when nothing is found. */
	static List<Placed> choose(char[] board, boolean[] blanks, List<Character> rack, int level, Random rnd) {
		if (!WordweaveDictionary.isAvailable()) return null;
		WordweaveAi ai = new WordweaveAi(board, blanks, rack);
		ai.generate();
		record Scored(List<Placed> move, int score) {
		}
		List<Scored> scored = new ArrayList<>();
		for (List<Placed> m : ai.found) {
			WordweaveRules.Result r = WordweaveRules.evaluate(board, blanks, m, ai.words::contains);
			if (r.ok()) scored.add(new Scored(m, r.score()));
		}
		if (scored.isEmpty()) return null;
		Collections.shuffle(scored, rnd);
		scored.sort(Comparator.comparingInt(Scored::score).reversed());
		int best = scored.get(0).score();
		return switch (level) {
			case Bots.HARD -> scored.get(0).move();
			case Bots.MEDIUM -> {
				List<Scored> good = new ArrayList<>();
				for (Scored s : scored) if (s.score() >= best * 0.6 && s.score() <= best * 0.9) good.add(s);
				yield (good.isEmpty() ? scored.get(Math.min(scored.size() - 1, scored.size() / 8)) : good.get(rnd.nextInt(good.size()))).move();
			}
			default -> {
				// the lower half, preferring short words without blanks
				List<Scored> low = new ArrayList<>();
				for (Scored s : scored.subList(scored.size() / 2, scored.size())) {
					boolean blank = s.move().stream().anyMatch(Placed::blank);
					if (!blank && s.move().size() <= 4) low.add(s);
				}
				if (low.isEmpty()) low = scored.subList(scored.size() / 2, scored.size());
				yield low.get(rnd.nextInt(low.size())).move();
			}
		};
	}

	/** Which rack tiles to swap when no word fits. Hard keeps blanks and one S and E. */
	static List<Integer> swapIndices(List<Character> rack, int level) {
		List<Integer> idx = new ArrayList<>();
		boolean keptS = false, keptE = false;
		for (int i = 0; i < rack.size(); i++) {
			char c = rack.get(i);
			if (level == Bots.HARD) {
				if (c == WordweaveRules.BLANK) continue;
				if (c == 'S' && !keptS) {
					keptS = true;
					continue;
				}
				if (c == 'E' && !keptE) {
					keptE = true;
					continue;
				}
			}
			idx.add(i);
		}
		if (idx.isEmpty()) for (int i = 0; i < rack.size(); i++) idx.add(i);
		return idx;
	}

	// ----- generation -----

	private int cell(int pos) {
		return horizontal ? line * S + pos : pos * S + line;
	}

	private char at(int pos) {
		return board[cell(pos)];
	}

	private boolean timeUp() {
		return found.size() >= MAX_CANDIDATES || System.nanoTime() > deadline || Thread.currentThread().isInterrupted();
	}

	private void generate() {
		boolean empty = true;
		for (char c : board) if (c != 0) empty = false;
		for (int o = 0; o < 2; o++) {
			horizontal = o == 0;
			for (line = 0; line < S; line++) {
				cross = crossChecks();
				boolean[] anchor = new boolean[S];
				for (int p = 0; p < S; p++) {
					int c = cell(p);
					if (board[c] != 0) continue;
					anchor[p] = empty ? c == WordweaveRules.CENTER : touches(c);
				}
				for (int p = 0; p < S; p++) {
					if (!anchor[p] || timeUp()) continue;
					if (p > 0 && at(p - 1) != 0) {
						// the word starts with the tiles already left of the anchor
						int start = p - 1;
						while (start > 0 && at(start - 1) != 0) start--;
						int node = 0;
						for (int k = start; k < p && node >= 0; k++) node = t.child(node, at(k) - 'A');
						if (node >= 0) extend(node, p, p, new ArrayList<>());
					} else {
						int limit = 0;
						for (int k = p - 1; k >= 0 && at(k) == 0 && !anchor[k]; k--) limit++;
						left(0, p, limit, new ArrayList<>());
					}
				}
			}
		}
	}

	private boolean touches(int c) {
		int r = c / S, k = c % S;
		return (r > 0 && board[c - S] != 0) || (r < S - 1 && board[c + S] != 0) || (k > 0 && board[c - 1] != 0) || (k < S - 1 && board[c + 1] != 0);
	}

	/** For each empty square of the line: the letters that make a word with the tiles across it. */
	private int[] crossChecks() {
		int[] mask = new int[S];
		for (int p = 0; p < S; p++) {
			int c = cell(p);
			if (board[c] != 0) continue;
			// across this line: the other direction
			int step = horizontal ? S : 1;
			StringBuilder before = new StringBuilder(), after = new StringBuilder();
			int q = c;
			while (horizontal ? q / S > 0 : q % S > 0) {
				q -= step;
				if (board[q] == 0) break;
				before.insert(0, board[q]);
			}
			q = c;
			while (horizontal ? q / S < S - 1 : q % S < S - 1) {
				q += step;
				if (board[q] == 0) break;
				after.append(board[q]);
			}
			if (before.isEmpty() && after.isEmpty()) {
				mask[p] = ALL;
				continue;
			}
			int m = 0;
			for (int l = 0; l < 26; l++) {
				if (words.contains(before.toString() + (char) ('A' + l) + after)) m |= 1 << l;
			}
			mask[p] = m;
		}
		return mask;
	}

	/** Builds the part of the word left of the anchor from rack tiles, then extends right. */
	private void left(int node, int anchor, int limit, List<Integer> letters) {
		// letters holds the tiles placed so far, left to right, ending just before the anchor
		extendFromLeft(node, anchor, letters);
		if (limit <= 0 || timeUp()) return;
		for (int c = t.first[node]; c != -1; c = t.next[c]) {
			int l = t.letter[c];
			if (rack[l] > 0) {
				rack[l]--;
				letters.add(l);
				left(c, anchor, limit - 1, letters);
				letters.remove(letters.size() - 1);
				rack[l]++;
			} else if (rack[26] > 0) {
				rack[26]--;
				letters.add(l + 100); // + 100 marks a blank
				left(c, anchor, limit - 1, letters);
				letters.remove(letters.size() - 1);
				rack[26]++;
			}
		}
	}

	private void extendFromLeft(int node, int anchor, List<Integer> letters) {
		List<Placed> placed = new ArrayList<>();
		int start = anchor - letters.size();
		for (int i = 0; i < letters.size(); i++) {
			int l = letters.get(i);
			boolean blank = l >= 100;
			placed.add(new Placed(cell(start + i), (char) ('A' + (blank ? l - 100 : l)), blank));
		}
		extend(node, anchor, anchor, placed);
	}

	private void extend(int node, int pos, int anchor, List<Placed> placed) {
		if (timeUp()) return;
		if (pos >= S || at(pos) == 0) {
			if (pos > anchor && t.end[node] && !placed.isEmpty()) found.add(new ArrayList<>(placed));
			if (pos >= S) return;
			int allowed = cross[pos];
			for (int c = t.first[node]; c != -1; c = t.next[c]) {
				int l = t.letter[c];
				if ((allowed & (1 << l)) == 0) continue;
				if (rack[l] > 0) {
					rack[l]--;
					placed.add(new Placed(cell(pos), (char) ('A' + l), false));
					extend(c, pos + 1, anchor, placed);
					placed.remove(placed.size() - 1);
					rack[l]++;
				}
				if (rack[26] > 0 && rack[l] == 0) {
					rack[26]--;
					placed.add(new Placed(cell(pos), (char) ('A' + l), true));
					extend(c, pos + 1, anchor, placed);
					placed.remove(placed.size() - 1);
					rack[26]++;
				}
			}
		} else {
			int c = t.child(node, at(pos) - 'A');
			if (c >= 0) extend(c, pos + 1, anchor, placed);
		}
	}
}
