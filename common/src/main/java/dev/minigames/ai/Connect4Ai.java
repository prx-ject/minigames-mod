package dev.minigames.ai;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import dev.minigames.game.Connect4Session;

/** Negamax with alpha-beta for Connect 4, on board[col][row] with row 0 at the bottom. */
final class Connect4Ai {
	private static final int C = Connect4Session.COLS, R = Connect4Session.ROWS;
	private static final int WIN = 1_000_000;
	private static final int[] ORDER = {3, 2, 4, 1, 5, 0, 6};

	private Connect4Ai() {
	}

	/** The best column for `me`; with `noise` > 0, sometimes a random legal column instead. */
	static int best(int[][] board, int me, int them, int depth, Random rnd, float noise) {
		int[][] b = new int[C][];
		for (int c = 0; c < C; c++) b[c] = board[c].clone();
		List<Integer> legal = new ArrayList<>();
		for (int c : ORDER) if (b[c][R - 1] == 0) legal.add(c);
		if (legal.isEmpty()) return 3;
		if (noise > 0 && rnd.nextFloat() < noise) return legal.get(rnd.nextInt(legal.size()));
		int bestScore = Integer.MIN_VALUE;
		List<Integer> bests = new ArrayList<>();
		for (int c : legal) {
			int r = drop(b, c, me);
			int score = wins(b, c, r, me) ? WIN : -negamax(b, depth - 1, -WIN - 1, WIN + 1, them, me, 1);
			b[c][r] = 0;
			if (score > bestScore) {
				bestScore = score;
				bests.clear();
			}
			if (score == bestScore) bests.add(c);
			if (Thread.currentThread().isInterrupted()) break;
		}
		return bests.get(rnd.nextInt(bests.size()));
	}

	private static int negamax(int[][] b, int depth, int alpha, int beta, int side, int other, int ply) {
		boolean any = false;
		for (int c = 0; c < C; c++) if (b[c][R - 1] == 0) any = true;
		if (!any) return 0;
		if (depth <= 0) return evaluate(b, side, other);
		int best = -WIN - 1;
		for (int c : ORDER) {
			if (b[c][R - 1] != 0) continue;
			int r = drop(b, c, side);
			int score;
			if (wins(b, c, r, side)) score = WIN - ply;
			else score = -negamax(b, depth - 1, -beta, -alpha, other, side, ply + 1);
			b[c][r] = 0;
			if (score > best) best = score;
			if (best > alpha) alpha = best;
			if (alpha >= beta) break;
		}
		return best;
	}

	private static int drop(int[][] b, int c, int disc) {
		for (int r = 0; r < R; r++) {
			if (b[c][r] == 0) {
				b[c][r] = disc;
				return r;
			}
		}
		return -1;
	}

	static boolean wins(int[][] b, int c, int r, int d) {
		int[][] dirs = {{1, 0}, {0, 1}, {1, 1}, {1, -1}};
		for (int[] dir : dirs) {
			int n = 1;
			for (int s = -1; s <= 1; s += 2) {
				int x = c + dir[0] * s, y = r + dir[1] * s;
				while (x >= 0 && x < C && y >= 0 && y < R && b[x][y] == d) {
					n++;
					x += dir[0] * s;
					y += dir[1] * s;
				}
			}
			if (n >= 4) return true;
		}
		return false;
	}

	/** Open windows of four: more of my discs in a window nobody blocks is better; centre column counts extra. */
	private static int evaluate(int[][] b, int me, int them) {
		int score = 0;
		for (int r = 0; r < R; r++) {
			if (b[3][r] == me) score += 3;
			else if (b[3][r] == them) score -= 3;
		}
		int[][] dirs = {{1, 0}, {0, 1}, {1, 1}, {1, -1}};
		for (int c = 0; c < C; c++) {
			for (int r = 0; r < R; r++) {
				for (int[] d : dirs) {
					int ec = c + d[0] * 3, er = r + d[1] * 3;
					if (ec < 0 || ec >= C || er < 0 || er >= R) continue;
					int mine = 0, theirs = 0;
					for (int k = 0; k < 4; k++) {
						int v = b[c + d[0] * k][r + d[1] * k];
						if (v == me) mine++;
						else if (v == them) theirs++;
					}
					if (theirs == 0) score += mine == 3 ? 50 : mine == 2 ? 6 : mine == 1 ? 1 : 0;
					else if (mine == 0) score -= theirs == 3 ? 60 : theirs == 2 ? 6 : theirs == 1 ? 1 : 0;
				}
			}
		}
		return score + threats(b, me) - threats(b, them);
	}

	/**
	 * Empty squares that would complete a four ("threats"). Late in the game, whoever is forced to
	 * play under the other side's threat loses, so a threat on the right row counts for much more:
	 * the first player wants threats on odd rows (1st, 3rd, 5th from the bottom), the second on even rows.
	 */
	private static int threats(int[][] b, int d) {
		int score = 0;
		boolean first = d == Connect4Session.FIRST;
		for (int c = 0; c < C; c++) {
			for (int r = 0; r < R; r++) {
				if (b[c][r] != 0) continue;
				b[c][r] = d;
				boolean t = wins(b, c, r, d);
				b[c][r] = 0;
				if (!t) continue;
				boolean goodRow = first ? r % 2 == 0 : r % 2 == 1;
				score += goodRow ? 90 : 25;
			}
		}
		return score;
	}
}
