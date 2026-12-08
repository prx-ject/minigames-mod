package dev.minigames.ai;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import dev.minigames.game.ChessPosition;
import dev.minigames.game.ChessPosition.Move;

/**
 * Alpha-beta search with material and piece-square tables.
 * Easy: one move deep with some randomness. Medium: three moves deep. Hard: iterative deepening to
 * five moves with a capture search at the leaves, stopped after about 1.5 seconds.
 */
final class ChessAi {
	private static final int MATE = 100_000;
	private static final int[] VALUE = {0, 100, 320, 330, 500, 900, 0};
	private static final long HARD_BUDGET_NS = 1_500_000_000L;

	// piece-square tables, from White's side, a8 first (rank 8 at the top as printed)
	private static final int[] PAWN = {
			0, 0, 0, 0, 0, 0, 0, 0,
			50, 50, 50, 50, 50, 50, 50, 50,
			10, 10, 20, 30, 30, 20, 10, 10,
			5, 5, 10, 25, 25, 10, 5, 5,
			0, 0, 0, 20, 20, 0, 0, 0,
			5, -5, -10, 0, 0, -10, -5, 5,
			5, 10, 10, -20, -20, 10, 10, 5,
			0, 0, 0, 0, 0, 0, 0, 0};
	private static final int[] KNIGHT = {
			-50, -40, -30, -30, -30, -30, -40, -50,
			-40, -20, 0, 0, 0, 0, -20, -40,
			-30, 0, 10, 15, 15, 10, 0, -30,
			-30, 5, 15, 20, 20, 15, 5, -30,
			-30, 0, 15, 20, 20, 15, 0, -30,
			-30, 5, 10, 15, 15, 10, 5, -30,
			-40, -20, 0, 5, 5, 0, -20, -40,
			-50, -40, -30, -30, -30, -30, -40, -50};
	private static final int[] BISHOP = {
			-20, -10, -10, -10, -10, -10, -10, -20,
			-10, 0, 0, 0, 0, 0, 0, -10,
			-10, 0, 5, 10, 10, 5, 0, -10,
			-10, 5, 5, 10, 10, 5, 5, -10,
			-10, 0, 10, 10, 10, 10, 0, -10,
			-10, 10, 10, 10, 10, 10, 10, -10,
			-10, 5, 0, 0, 0, 0, 5, -10,
			-20, -10, -10, -10, -10, -10, -10, -20};
	private static final int[] ROOK = {
			0, 0, 0, 0, 0, 0, 0, 0,
			5, 10, 10, 10, 10, 10, 10, 5,
			-5, 0, 0, 0, 0, 0, 0, -5,
			-5, 0, 0, 0, 0, 0, 0, -5,
			-5, 0, 0, 0, 0, 0, 0, -5,
			-5, 0, 0, 0, 0, 0, 0, -5,
			-5, 0, 0, 0, 0, 0, 0, -5,
			0, 0, 0, 5, 5, 0, 0, 0};
	private static final int[] QUEEN = {
			-20, -10, -10, -5, -5, -10, -10, -20,
			-10, 0, 0, 0, 0, 0, 0, -10,
			-10, 0, 5, 5, 5, 5, 0, -10,
			-5, 0, 5, 5, 5, 5, 0, -5,
			0, 0, 5, 5, 5, 5, 0, -5,
			-10, 5, 5, 5, 5, 5, 0, -10,
			-10, 0, 5, 0, 0, 0, 0, -10,
			-20, -10, -10, -5, -5, -10, -10, -20};
	private static final int[] KING_MID = {
			-30, -40, -40, -50, -50, -40, -40, -30,
			-30, -40, -40, -50, -50, -40, -40, -30,
			-30, -40, -40, -50, -50, -40, -40, -30,
			-30, -40, -40, -50, -50, -40, -40, -30,
			-20, -30, -30, -40, -40, -30, -30, -20,
			-10, -20, -20, -20, -20, -20, -20, -10,
			20, 20, 0, 0, 0, 0, 20, 20,
			20, 30, 10, 0, 0, 10, 30, 20};
	private static final int[] KING_END = {
			-50, -40, -30, -20, -20, -30, -40, -50,
			-30, -20, -10, 0, 0, -10, -20, -30,
			-30, -10, 20, 30, 30, 20, -10, -30,
			-30, -10, 30, 40, 40, 30, -10, -30,
			-30, -10, 30, 40, 40, 30, -10, -30,
			-30, -10, 20, 30, 30, 20, -10, -30,
			-30, -30, 0, 0, 0, 0, -30, -30,
			-50, -30, -30, -30, -30, -30, -30, -50};
	private static final int[][] TABLES = {null, PAWN, KNIGHT, BISHOP, ROOK, QUEEN, KING_MID};

	private static final class Timeout extends RuntimeException {
		Timeout() {
			super(null, null, false, false);
		}
	}

	private final long deadline;
	private final boolean quiesce;
	/** Positions already seen this game: going back to one counts as a draw. */
	private final java.util.Set<String> seen;
	private long nodes;

	private ChessAi(long deadline, boolean quiesce, List<String> history) {
		this.deadline = deadline;
		this.quiesce = quiesce;
		this.seen = new java.util.HashSet<>(history);
	}

	/** Picks a move for the side to move, or null if there is none. {@code history} holds the game's earlier positions. */
	static Move best(ChessPosition pos, List<String> history, int level, Random rnd) {
		List<Move> legal = pos.legalMoves();
		if (legal.isEmpty()) return null;
		if (legal.size() == 1) return legal.get(0);
		return switch (level) {
			case Bots.EASY -> new ChessAi(Long.MAX_VALUE, false, history).root(pos, legal, 1, rnd, 90);
			case Bots.MEDIUM -> new ChessAi(Long.MAX_VALUE, true, history).root(pos, legal, 3, rnd, 25);
			default -> {
				ChessAi ai = new ChessAi(System.nanoTime() + HARD_BUDGET_NS, true, history);
				Move best = ai.root(pos, legal, 2, rnd, 0);
				for (int depth = 3; depth <= 5; depth++) {
					try {
						best = ai.root(pos, legal, depth, rnd, 0);
					} catch (Timeout t) {
						break;
					}
				}
				yield best;
			}
		};
	}

	/** Searches every root move; `noise` adds up to that many centipawns of randomness per move. */
	private Move root(ChessPosition pos, List<Move> legal, int depth, Random rnd, int noise) {
		List<Move> ordered = new ArrayList<>(legal);
		order(pos, ordered);
		int best = Integer.MIN_VALUE;
		List<Move> bests = new ArrayList<>();
		int alpha = -MATE - 1;
		for (Move m : ordered) {
			ChessPosition n = pos.copy();
			n.apply(m);
			// one below the best so far, so a move that ties it gets an exact score
			// repeating an earlier position heads for a draw by repetition: worth 0 to both sides,
			// so the computer avoids it when it's ahead and welcomes it when it's behind
			int score = seen.contains(n.repetitionKey()) ? 0 : -search(n, depth - 1, -MATE - 1, noise > 0 ? MATE + 1 : -(alpha - 1), 1);
			if (noise > 0) score += rnd.nextInt(noise * 2 + 1) - noise;
			if (score > best) {
				best = score;
				bests.clear();
			}
			if (score == best) bests.add(m);
			if (score > alpha) alpha = score;
		}
		return bests.get(rnd.nextInt(bests.size()));
	}

	private void checkTime() {
		if ((++nodes & 1023) == 0 && (System.nanoTime() > deadline || Thread.currentThread().isInterrupted())) throw new Timeout();
	}

	private int search(ChessPosition pos, int depth, int alpha, int beta, int ply) {
		checkTime();
		if (pos.halfmoveClock() >= 100) return 0;
		if (depth <= 0) return quiesce ? quiescence(pos, alpha, beta, 0) : evaluate(pos) * pos.sideToMove();
		int side = pos.sideToMove();
		List<Move> moves = pos.pseudoLegalMoves();
		order(pos, moves);
		boolean any = false;
		int best = -MATE - 1;
		for (Move m : moves) {
			ChessPosition n = pos.copy();
			n.apply(m);
			if (n.inCheck(side)) continue;
			any = true;
			int score = -search(n, depth - 1, -beta, -alpha, ply + 1);
			if (score > best) best = score;
			if (score > alpha) alpha = score;
			if (alpha >= beta) break;
		}
		if (!any) return pos.inCheck(side) ? -MATE + ply : 0;
		return best;
	}

	/** Captures only, until the position is quiet. */
	private int quiescence(ChessPosition pos, int alpha, int beta, int qply) {
		checkTime();
		int side = pos.sideToMove();
		int stand = evaluate(pos) * side;
		if (stand >= beta) return stand;
		if (stand > alpha) alpha = stand;
		if (qply > 6) return stand;
		List<Move> moves = new ArrayList<>();
		for (Move m : pos.pseudoLegalMoves()) {
			if (pos.capturedBy(m) != ChessPosition.EMPTY || m.promo() == ChessPosition.QUEEN) moves.add(m);
		}
		order(pos, moves);
		for (Move m : moves) {
			ChessPosition n = pos.copy();
			n.apply(m);
			if (n.inCheck(side)) continue;
			int score = -quiescence(n, -beta, -alpha, qply + 1);
			if (score >= beta) return score;
			if (score > alpha) alpha = score;
		}
		return alpha;
	}

	/** Most valuable victim first, least valuable attacker first; promotions early. */
	private static void order(ChessPosition pos, List<Move> moves) {
		moves.sort((a, b) -> Integer.compare(orderScore(pos, b), orderScore(pos, a)));
	}

	private static int orderScore(ChessPosition pos, Move m) {
		int victim = Math.abs(pos.capturedBy(m));
		int score = 0;
		if (victim != 0) score += 10 * VALUE[victim] - VALUE[Math.abs(pos.piece(m.from()))] / 10 + 10_000;
		if (m.promo() != 0) score += VALUE[m.promo()] + 5_000;
		return score;
	}

	/** Static score in centipawns from White's side. */
	static int evaluate(ChessPosition pos) {
		int material = 0;
		for (int s = 0; s < 64; s++) {
			int p = pos.piece(s);
			int t = Math.abs(p);
			if (t == ChessPosition.QUEEN || t == ChessPosition.ROOK || t == ChessPosition.KNIGHT || t == ChessPosition.BISHOP) material += VALUE[t];
		}
		boolean endgame = material <= 2 * (VALUE[ChessPosition.ROOK] + VALUE[ChessPosition.BISHOP]);
		int score = 0;
		for (int s = 0; s < 64; s++) {
			int p = pos.piece(s);
			if (p == ChessPosition.EMPTY) continue;
			int t = Math.abs(p);
			int f = ChessPosition.file(s), r = ChessPosition.rank(s);
			int idx = p > 0 ? (7 - r) * 8 + f : r * 8 + f;
			int[] table = t == ChessPosition.KING && endgame ? KING_END : TABLES[t];
			int v = VALUE[t] + table[idx];
			score += p > 0 ? v : -v;
		}
		return score;
	}
}
