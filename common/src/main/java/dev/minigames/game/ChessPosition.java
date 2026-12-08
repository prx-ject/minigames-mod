package dev.minigames.game;

import java.util.ArrayList;
import java.util.List;

/**
 * A self-contained chess position with full legal move generation: check, castling (with all its
 * conditions), en passant and promotion. Squares are 0..63, index = rank * 8 + file, where rank 0
 * is White's back rank. Pieces are signed: positive for White, negative for Black.
 */
public final class ChessPosition {
	public static final int EMPTY = 0, PAWN = 1, KNIGHT = 2, BISHOP = 3, ROOK = 4, QUEEN = 5, KING = 6;
	public static final int WHITE = 1, BLACK = -1;
	private static final int WK = 1, WQ = 2, BK = 4, BQ = 8;
	private static final int[][] KNIGHT_STEPS = {{1, 2}, {2, 1}, {2, -1}, {1, -2}, {-1, -2}, {-2, -1}, {-2, 1}, {-1, 2}};
	private static final int[][] KING_STEPS = {{1, 0}, {1, 1}, {0, 1}, {-1, 1}, {-1, 0}, {-1, -1}, {0, -1}, {1, -1}};
	private static final int[][] ROOK_DIRS = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
	private static final int[][] BISHOP_DIRS = {{1, 1}, {1, -1}, {-1, 1}, {-1, -1}};
	private static final String LETTERS = " PNBRQK";

	/** A move; promo is the piece type promoted to (KNIGHT..QUEEN) or 0. */
	public record Move(int from, int to, int promo) {
	}

	private final int[] sq = new int[64];
	private int side = WHITE;
	private int castling;
	private int ep = -1;
	private int halfmove;
	private int fullmove = 1;

	private ChessPosition() {
	}

	public static ChessPosition start() {
		ChessPosition p = new ChessPosition();
		int[] back = {ROOK, KNIGHT, BISHOP, QUEEN, KING, BISHOP, KNIGHT, ROOK};
		for (int f = 0; f < 8; f++) {
			p.sq[f] = back[f];
			p.sq[8 + f] = PAWN;
			p.sq[48 + f] = -PAWN;
			p.sq[56 + f] = -back[f];
		}
		p.castling = WK | WQ | BK | BQ;
		return p;
	}

	/** Loads a position from FEN (used for testing the rules). */
	public static ChessPosition fromFen(String fen) {
		ChessPosition p = new ChessPosition();
		String[] f = fen.trim().split("\\s+");
		int rank = 7, file = 0;
		for (char c : f[0].toCharArray()) {
			if (c == '/') {
				rank--;
				file = 0;
			} else if (Character.isDigit(c)) {
				file += c - '0';
			} else {
				int type = LETTERS.indexOf(Character.toUpperCase(c));
				p.sq[rank * 8 + file] = Character.isUpperCase(c) ? type : -type;
				file++;
			}
		}
		p.side = f.length > 1 && f[1].equals("b") ? BLACK : WHITE;
		if (f.length > 2) {
			for (char c : f[2].toCharArray()) {
				p.castling |= switch (c) {
					case 'K' -> WK;
					case 'Q' -> WQ;
					case 'k' -> BK;
					case 'q' -> BQ;
					default -> 0;
				};
			}
		}
		p.ep = f.length > 3 ? parse(f[3]) : -1;
		p.halfmove = f.length > 4 ? Integer.parseInt(f[4]) : 0;
		p.fullmove = f.length > 5 ? Integer.parseInt(f[5]) : 1;
		return p;
	}

	public ChessPosition copy() {
		ChessPosition p = new ChessPosition();
		System.arraycopy(sq, 0, p.sq, 0, 64);
		p.side = side;
		p.castling = castling;
		p.ep = ep;
		p.halfmove = halfmove;
		p.fullmove = fullmove;
		return p;
	}

	// ----- queries -----

	public int piece(int s) {
		return sq[s];
	}

	public int sideToMove() {
		return side;
	}

	public int halfmoveClock() {
		return halfmove;
	}

	public int fullmoveNumber() {
		return fullmove;
	}

	public static int file(int s) {
		return s & 7;
	}

	public static int rank(int s) {
		return s >> 3;
	}

	public static String name(int s) {
		return "" + (char) ('a' + file(s)) + (rank(s) + 1);
	}

	/** Parses "e4" into a square, or -1. */
	public static int parse(String s) {
		if (s == null || s.length() != 2) return -1;
		int f = s.charAt(0) - 'a', r = s.charAt(1) - '1';
		return f < 0 || f > 7 || r < 0 || r > 7 ? -1 : r * 8 + f;
	}

	public static char letter(int type) {
		return LETTERS.charAt(Math.abs(type));
	}

	public int kingSquare(int color) {
		for (int s = 0; s < 64; s++) {
			if (sq[s] == KING * color) return s;
		}
		return -1;
	}

	public boolean inCheck(int color) {
		int k = kingSquare(color);
		return k >= 0 && attacked(k, -color);
	}

	/** True if a piece of color `by` attacks square s. */
	public boolean attacked(int s, int by) {
		int f = file(s), r = rank(s);
		// pawns: a pawn of `by` attacks diagonally forward, so it stands one rank behind s
		int pr = r - by;
		if (pr >= 0 && pr < 8) {
			for (int df = -1; df <= 1; df += 2) {
				int pf = f + df;
				if (pf >= 0 && pf < 8 && sq[pr * 8 + pf] == PAWN * by) return true;
			}
		}
		for (int[] d : KNIGHT_STEPS) {
			int nf = f + d[0], nr = r + d[1];
			if (in(nf, nr) && sq[nr * 8 + nf] == KNIGHT * by) return true;
		}
		for (int[] d : KING_STEPS) {
			int nf = f + d[0], nr = r + d[1];
			if (in(nf, nr) && sq[nr * 8 + nf] == KING * by) return true;
		}
		if (slides(f, r, ROOK_DIRS, by, ROOK)) return true;
		return slides(f, r, BISHOP_DIRS, by, BISHOP);
	}

	private boolean slides(int f, int r, int[][] dirs, int by, int type) {
		for (int[] d : dirs) {
			int nf = f + d[0], nr = r + d[1];
			while (in(nf, nr)) {
				int p = sq[nr * 8 + nf];
				if (p != EMPTY) {
					if (p == type * by || p == QUEEN * by) return true;
					break;
				}
				nf += d[0];
				nr += d[1];
			}
		}
		return false;
	}

	private static boolean in(int f, int r) {
		return f >= 0 && f < 8 && r >= 0 && r < 8;
	}

	// ----- move generation -----

	/** All legal moves for the side to move. */
	public List<Move> legalMoves() {
		List<Move> out = new ArrayList<>();
		for (Move m : pseudoMoves()) {
			ChessPosition n = copy();
			n.apply(m);
			if (!n.inCheck(side)) out.add(m);
		}
		return out;
	}

	/** Legal moves of the piece on one square. */
	public List<Move> legalMovesFrom(int from) {
		List<Move> out = new ArrayList<>();
		for (Move m : legalMoves()) {
			if (m.from() == from) out.add(m);
		}
		return out;
	}

	/** The legal move matching from/to/promo, or null. promo 0 never matches a promotion. */
	public Move findLegal(int from, int to, int promo) {
		for (Move m : legalMoves()) {
			if (m.from() == from && m.to() == to && m.promo() == promo) return m;
		}
		return null;
	}

	/** Moves that may leave the mover's own king in check (for the computer player's search). */
	public List<Move> pseudoLegalMoves() {
		return pseudoMoves();
	}

	private List<Move> pseudoMoves() {
		List<Move> out = new ArrayList<>();
		for (int s = 0; s < 64; s++) {
			int p = sq[s];
			if (p == EMPTY || Integer.signum(p) != side) continue;
			int f = file(s), r = rank(s);
			switch (Math.abs(p)) {
				case PAWN -> pawnMoves(s, f, r, out);
				case KNIGHT -> steps(s, f, r, KNIGHT_STEPS, out);
				case BISHOP -> slideMoves(s, f, r, BISHOP_DIRS, out);
				case ROOK -> slideMoves(s, f, r, ROOK_DIRS, out);
				case QUEEN -> {
					slideMoves(s, f, r, ROOK_DIRS, out);
					slideMoves(s, f, r, BISHOP_DIRS, out);
				}
				case KING -> {
					steps(s, f, r, KING_STEPS, out);
					castleMoves(s, out);
				}
				default -> {
				}
			}
		}
		return out;
	}

	private void pawnMoves(int s, int f, int r, List<Move> out) {
		int nr = r + side;
		if (nr < 0 || nr > 7) return;
		int one = nr * 8 + f;
		if (sq[one] == EMPTY) {
			addPawn(s, one, out);
			int startRank = side == WHITE ? 1 : 6;
			int two = (r + 2 * side) * 8 + f;
			if (r == startRank && sq[two] == EMPTY) out.add(new Move(s, two, 0));
		}
		for (int df = -1; df <= 1; df += 2) {
			int nf = f + df;
			if (nf < 0 || nf > 7) continue;
			int t = nr * 8 + nf;
			if ((sq[t] != EMPTY && Integer.signum(sq[t]) == -side) || t == ep) addPawn(s, t, out);
		}
	}

	private void addPawn(int from, int to, List<Move> out) {
		int r = rank(to);
		if (r == 7 || r == 0) {
			for (int promo : new int[] {QUEEN, ROOK, BISHOP, KNIGHT}) out.add(new Move(from, to, promo));
		} else {
			out.add(new Move(from, to, 0));
		}
	}

	private void steps(int s, int f, int r, int[][] steps, List<Move> out) {
		for (int[] d : steps) {
			int nf = f + d[0], nr = r + d[1];
			if (!in(nf, nr)) continue;
			int t = nr * 8 + nf;
			if (sq[t] == EMPTY || Integer.signum(sq[t]) == -side) out.add(new Move(s, t, 0));
		}
	}

	private void slideMoves(int s, int f, int r, int[][] dirs, List<Move> out) {
		for (int[] d : dirs) {
			int nf = f + d[0], nr = r + d[1];
			while (in(nf, nr)) {
				int t = nr * 8 + nf;
				if (sq[t] == EMPTY) {
					out.add(new Move(s, t, 0));
				} else {
					if (Integer.signum(sq[t]) == -side) out.add(new Move(s, t, 0));
					break;
				}
				nf += d[0];
				nr += d[1];
			}
		}
	}

	private void castleMoves(int s, List<Move> out) {
		int base = side == WHITE ? 0 : 56;
		if (s != base + 4 || attacked(s, -side)) return;
		int kingSide = side == WHITE ? WK : BK, queenSide = side == WHITE ? WQ : BQ;
		if ((castling & kingSide) != 0 && sq[base + 7] == ROOK * side
				&& sq[base + 5] == EMPTY && sq[base + 6] == EMPTY
				&& !attacked(base + 5, -side) && !attacked(base + 6, -side)) {
			out.add(new Move(s, base + 6, 0));
		}
		if ((castling & queenSide) != 0 && sq[base] == ROOK * side
				&& sq[base + 1] == EMPTY && sq[base + 2] == EMPTY && sq[base + 3] == EMPTY
				&& !attacked(base + 3, -side) && !attacked(base + 2, -side)) {
			out.add(new Move(s, base + 2, 0));
		}
	}

	// ----- making moves -----

	/** The piece a move captures (signed), or EMPTY. Call before applying it. */
	public int capturedBy(Move m) {
		int p = sq[m.from()];
		if (Math.abs(p) == PAWN && m.to() == ep && sq[m.to()] == EMPTY) return -PAWN * Integer.signum(p);
		return sq[m.to()];
	}

	/** Applies a move (assumed legal or pseudo-legal) and switches the side to move. */
	public void apply(Move m) {
		int from = m.from(), to = m.to();
		int p = sq[from];
		int captured = sq[to];
		boolean pawn = Math.abs(p) == PAWN;
		if (pawn && to == ep && captured == EMPTY) {
			int victim = to - side * 8;
			captured = sq[victim];
			sq[victim] = EMPTY;
		}
		sq[to] = m.promo() != 0 ? m.promo() * side : p;
		sq[from] = EMPTY;
		if (Math.abs(p) == KING && Math.abs(to - from) == 2) {
			int rookFrom = to > from ? from + 3 : from - 4;
			int rookTo = to > from ? from + 1 : from - 1;
			sq[rookTo] = sq[rookFrom];
			sq[rookFrom] = EMPTY;
		}
		if (Math.abs(p) == KING) castling &= side == WHITE ? ~(WK | WQ) : ~(BK | BQ);
		castling &= ~cornerRight(from);
		castling &= ~cornerRight(to);
		ep = pawn && Math.abs(to - from) == 16 ? (from + to) / 2 : -1;
		halfmove = pawn || captured != EMPTY ? 0 : halfmove + 1;
		if (side == BLACK) fullmove++;
		side = -side;
	}

	private static int cornerRight(int s) {
		return switch (s) {
			case 0 -> WQ;
			case 7 -> WK;
			case 56 -> BQ;
			case 63 -> BK;
			default -> 0;
		};
	}

	// ----- game end helpers -----

	/** Kings only, king + one minor, or only bishops all on one square color. */
	public boolean insufficientMaterial() {
		int minors = 0, bishops = 0, others = 0;
		int bishopColors = 0;
		for (int s = 0; s < 64; s++) {
			int t = Math.abs(sq[s]);
			if (t == EMPTY || t == KING) continue;
			if (t == KNIGHT) minors++;
			else if (t == BISHOP) {
				bishops++;
				bishopColors |= 1 << ((file(s) + rank(s)) & 1);
			} else others++;
		}
		if (others > 0) return false;
		if (minors + bishops <= 1) return true;
		return minors == 0 && bishopColors != 3;
	}

	/** Position key for repetition: pieces, side, castling rights and a usable en passant square. */
	public String repetitionKey() {
		StringBuilder b = new StringBuilder(80);
		for (int s = 0; s < 64; s++) b.append((char) ('a' + sq[s] + 6));
		b.append(side).append(castling);
		if (ep >= 0) {
			boolean usable = false;
			for (Move m : legalMoves()) {
				if (m.to() == ep && Math.abs(sq[m.from()]) == PAWN) {
					usable = true;
					break;
				}
			}
			if (usable) b.append('e').append(ep);
		}
		return b.toString();
	}

	/** Standard algebraic notation for a legal move in this position. */
	public String san(Move m) {
		int p = sq[m.from()];
		int type = Math.abs(p);
		StringBuilder b = new StringBuilder();
		if (type == KING && Math.abs(m.to() - m.from()) == 2) {
			b.append(m.to() > m.from() ? "O-O" : "O-O-O");
		} else {
			boolean capture = capturedBy(m) != EMPTY;
			if (type == PAWN) {
				if (capture) b.append((char) ('a' + file(m.from()))).append('x');
				b.append(name(m.to()));
				if (m.promo() != 0) b.append('=').append(letter(m.promo()));
			} else {
				b.append(letter(type));
				boolean clash = false, sameFile = false, sameRank = false;
				for (Move o : legalMoves()) {
					if (o.to() == m.to() && o.from() != m.from() && sq[o.from()] == p) {
						clash = true;
						if (file(o.from()) == file(m.from())) sameFile = true;
						if (rank(o.from()) == rank(m.from())) sameRank = true;
					}
				}
				if (clash) {
					if (!sameFile) b.append((char) ('a' + file(m.from())));
					else if (!sameRank) b.append(rank(m.from()) + 1);
					else b.append(name(m.from()));
				}
				if (capture) b.append('x');
				b.append(name(m.to()));
			}
		}
		ChessPosition n = copy();
		n.apply(m);
		if (n.inCheck(n.side)) b.append(n.legalMoves().isEmpty() ? '#' : '+');
		return b.toString();
	}
}
