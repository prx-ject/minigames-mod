package dev.minigames.ai;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Objects;
import java.util.Random;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import dev.minigames.MinigamesClient;
import dev.minigames.game.BattleshipSession;
import dev.minigames.game.ChessSession;
import dev.minigames.game.Connect4Session;
import dev.minigames.game.GameSession;
import dev.minigames.game.RpsSession;
import dev.minigames.game.TicTacToeSession;
import dev.minigames.game.WordweaveSession;

/**
 * Computer opponents for offline games. Each bot plays through its own copy of the game's rules
 * (a {@link GameSession} of kind BOT) linked to the player's session, so moves travel the same
 * message path as against a person. Thinking happens on a background thread; the move is played
 * on the game thread after a short, natural-looking pause.
 */
public final class Bots {
	public static final String[] LEVELS = {"Easy", "Medium", "Hard"};
	public static final int EASY = 0, MEDIUM = 1, HARD = 2;

	private static final List<Bot> BOTS = new ArrayList<>();
	private static final ExecutorService POOL = Executors.newSingleThreadExecutor(r -> {
		Thread t = new Thread(r, "Minigames AI");
		t.setDaemon(true);
		t.setPriority(Thread.MIN_PRIORITY);
		return t;
	});

	private Bots() {
	}

	/** Starts a computer player on its own session. */
	public static void start(GameSession session, int level) {
		Brain brain = brainFor(session);
		if (brain == null) return;
		BOTS.add(new Bot(session, Math.max(EASY, Math.min(HARD, level)), brain));
	}

	/** True if there's a computer opponent for this game. */
	public static boolean supports(String gameId) {
		return switch (gameId) {
			case "tictactoe", "connect4", "rps", "battleship", "chess", "wordweave", "blackjack" -> true;
			default -> false;
		};
	}

	static Brain brainFor(GameSession s) {
		if (s instanceof TicTacToeSession) return new TicTacToeBrain();
		if (s instanceof Connect4Session) return new Connect4Brain();
		if (s instanceof RpsSession) return new RpsBrain();
		if (s instanceof BattleshipSession) return new BattleshipBrain();
		if (s instanceof ChessSession) return new ChessBrain();
		if (s instanceof WordweaveSession) return new WordweaveBrain();
		return null;
	}

	/** Called every client tick. */
	public static void tick() {
		for (Iterator<Bot> it = BOTS.iterator(); it.hasNext();) {
			Bot b = it.next();
			if (b.session.isEnded()) {
				b.cancel();
				it.remove();
				continue;
			}
			try {
				b.tick();
			} catch (RuntimeException e) {
				MinigamesClient.LOGGER.error("Minigames: the computer player failed", e);
				b.cancel();
			}
		}
	}

	/** Decides what a bot does in one game. */
	interface Brain {
		/** Looks at the bot's session and, when it has something to do, asks for it with {@link Bot#want}. */
		void tick(Bot bot);
	}

	/** One computer player. */
	static final class Bot {
		final GameSession session;
		final int level;
		final Random rnd = new Random();
		private final Brain brain;
		private Object key;
		private Future<Runnable> job;
		private long readyAt;

		Bot(GameSession session, int level, Brain brain) {
			this.session = session;
			this.level = level;
			this.brain = brain;
		}

		/**
		 * Asks for an action for the situation named by {@code key}. Does nothing if that situation is
		 * already being handled. {@code work} runs on the background thread and returns what to do on
		 * the game thread (or null for nothing); it must only use the snapshot it was given.
		 */
		void want(Object key, long delayMs, Callable<Runnable> work) {
			if (Objects.equals(key, this.key)) return;
			cancel();
			this.key = key;
			readyAt = MinigamesClient.now() + delayMs;
			job = POOL.submit(work);
		}

		/** A natural pause before a move: quick for easy moves, a little longer otherwise. */
		long thinkTime(long min, long max) {
			return min + (long) (rnd.nextDouble() * (max - min));
		}

		void cancel() {
			if (job != null) job.cancel(true);
			job = null;
		}

		void tick() {
			brain.tick(this);
			if (job != null && job.isDone() && MinigamesClient.now() >= readyAt) {
				Future<Runnable> j = job;
				job = null;
				Runnable action;
				try {
					action = j.get();
				} catch (Exception e) {
					MinigamesClient.LOGGER.error("Minigames: the computer player failed to think", e);
					return;
				}
				if (action != null && !session.isEnded()) action.run();
			}
		}

		/** Accepts a rematch the player asked for. */
		void acceptRematch(boolean over, boolean iWant, boolean theyWant, Object round, Runnable request) {
			if (over && theyWant && !iWant) want("rematch" + round, thinkTime(700, 1300), () -> request);
		}
	}

	// ----- Tic Tac Toe -----

	private static final class TicTacToeBrain implements Brain {
		private static final int[][] LINES = {{0, 1, 2}, {3, 4, 5}, {6, 7, 8}, {0, 3, 6}, {1, 4, 7}, {2, 5, 8}, {0, 4, 8}, {2, 4, 6}};

		@Override
		public void tick(Bot bot) {
			TicTacToeSession s = (TicTacToeSession) bot.session;
			bot.acceptRematch(s.isOver(), s.iWantRematch(), s.theyWantRematch(), s.roundStartedAt(), s::requestRematch);
			if (!s.isMyTurn()) return;
			int[] b = new int[9];
			int filled = 0;
			for (int i = 0; i < 9; i++) {
				b[i] = s.cell(i);
				if (b[i] != TicTacToeSession.EMPTY) filled++;
			}
			int me = s.myMark(), them = s.theirMark();
			int level = bot.level;
			Random rnd = bot.rnd;
			bot.want("move" + s.roundStartedAt() + ":" + filled, bot.thinkTime(450, 1000), () -> {
				int cell = choose(b, me, them, level, rnd);
				return () -> s.play(cell);
			});
		}

		static int choose(int[] b, int me, int them, int level, Random rnd) {
			List<Integer> free = new ArrayList<>();
			for (int i = 0; i < 9; i++) {
				if (b[i] == TicTacToeSession.EMPTY) free.add(i);
			}
			if (level == EASY || (level == MEDIUM && rnd.nextFloat() < 0.45f)) return free.get(rnd.nextInt(free.size()));
			int best = Integer.MIN_VALUE;
			List<Integer> bests = new ArrayList<>();
			for (int i : free) {
				b[i] = me;
				int v = -minimax(b, them, me, 1);
				b[i] = TicTacToeSession.EMPTY;
				if (v > best) {
					best = v;
					bests.clear();
				}
				if (v == best) bests.add(i);
			}
			return bests.get(rnd.nextInt(bests.size()));
		}

		/** Score for `side` to move: +(10 - depth) for a win, 0 for a draw. */
		private static int minimax(int[] b, int side, int other, int depth) {
			int w = winner(b);
			if (w != 0) return w == side ? 10 - depth : depth - 10;
			int best = Integer.MIN_VALUE;
			boolean any = false;
			for (int i = 0; i < 9; i++) {
				if (b[i] != TicTacToeSession.EMPTY) continue;
				any = true;
				b[i] = side;
				best = Math.max(best, -minimax(b, other, side, depth + 1));
				b[i] = TicTacToeSession.EMPTY;
			}
			return any ? best : 0;
		}

		static int winner(int[] b) {
			for (int[] l : LINES) {
				if (b[l[0]] != 0 && b[l[0]] == b[l[1]] && b[l[0]] == b[l[2]]) return b[l[0]];
			}
			return 0;
		}
	}

	// ----- Connect 4 -----

	private static final class Connect4Brain implements Brain {
		@Override
		public void tick(Bot bot) {
			Connect4Session s = (Connect4Session) bot.session;
			bot.acceptRematch(s.isOver(), s.iWantRematch(), s.theyWantRematch(), s.roundStartedAt(), s::requestRematch);
			if (!s.isMyTurn()) return;
			int[][] b = s.boardCopy();
			int filled = 0;
			for (int[] col : b) {
				for (int v : col) if (v != 0) filled++;
			}
			int me = s.myDisc(), them = s.theirDisc();
			int depth = new int[] {2, 4, 8}[bot.level];
			// Hard looks further once the board fills up, where Connect 4's long parity traps decide games
			int empty = Connect4Session.COLS * Connect4Session.ROWS - filled;
			if (bot.level == HARD && empty <= 22) depth = Math.max(depth, Math.min(empty, 12));
			final int searchDepth = depth;
			Random rnd = bot.rnd;
			bot.want("move" + s.roundStartedAt() + ":" + filled, bot.thinkTime(500, 1100), () -> {
				int col = Connect4Ai.best(b, me, them, searchDepth, rnd, bot.level == EASY ? 0.25f : bot.level == MEDIUM ? 0.08f : 0f);
				return () -> s.play(col);
			});
		}
	}

	// ----- Rock Paper Scissors -----

	private static final class RpsBrain implements Brain {
		private final int[] seen = new int[3];
		private Object counted;

		@Override
		public void tick(Bot bot) {
			RpsSession s = (RpsSession) bot.session;
			bot.acceptRematch(s.isMatchOver(), s.iWantRematch(), s.theyWantRematch(), s.myMatchWins() + ":" + s.theirMatchWins(), s::requestRematch);
			RpsSession.Throw last = s.lastThrow();
			if (last != null && counted != last) {
				counted = last;
				seen[last.theirs()]++;
			}
			if (!s.canPick()) return;
			int level = bot.level;
			Random rnd = bot.rnd;
			int[] counts = seen.clone();
			int lastTheirs = last == null ? -1 : last.theirs();
			bot.want(last == null ? "first" + s.myMatchWins() + s.theirMatchWins() : last, bot.thinkTime(600, 1400), () -> {
				int c;
				if (level == HARD && lastTheirs >= 0 && rnd.nextFloat() < 0.6f) {
					// people tend to favour one throw: beat the one they've thrown most
					int fav = 0;
					for (int i = 1; i < 3; i++) if (counts[i] > counts[fav]) fav = i;
					c = (fav + 1) % 3;
				} else {
					c = rnd.nextInt(3);
				}
				final int pick = c;
				return () -> s.pick(pick);
			});
		}
	}

	// ----- Battleship -----

	private static final class BattleshipBrain implements Brain {
		@Override
		public void tick(Bot bot) {
			BattleshipSession s = (BattleshipSession) bot.session;
			bot.acceptRematch(s.phase() == BattleshipSession.Phase.OVER, s.iWantRematch(), s.theyWantRematch(), s.myWins() + ":" + s.theirWins(), s::requestRematch);
			if (s.phase() == BattleshipSession.Phase.PLACING && !s.iReady()) {
				bot.want("place" + s.myWins() + ":" + s.theirWins(), bot.thinkTime(1200, 2500), () -> () -> {
					if (s.phase() != BattleshipSession.Phase.PLACING || s.iReady()) return;
					s.randomize();
					s.ready();
				});
				return;
			}
			if (s.phase() != BattleshipSession.Phase.BATTLE || !s.myShot()) return;
			int[] shots = s.myShotsCopy();
			int taken = 0;
			for (int v : shots) if (v != BattleshipSession.NONE) taken++;
			boolean[] sunkCell = new boolean[shots.length];
			for (BattleshipSession.Sunk sk : s.enemySunk()) {
				for (int c : sk.cells()) sunkCell[c] = true;
			}
			List<Integer> left = new ArrayList<>();
			for (int i = 0; i < BattleshipSession.SHIPS; i++) {
				if (!s.enemyShipSunk(i)) left.add(BattleshipSession.SHIP_SIZES[i]);
			}
			int level = bot.level;
			Random rnd = bot.rnd;
			bot.want("shot" + s.myWins() + ":" + s.theirWins() + ":" + taken, bot.thinkTime(500, 1100), () -> {
				int cell = BattleshipAi.choose(shots, sunkCell, left, level, rnd);
				return () -> s.fire(cell);
			});
		}
	}

	// ----- Chess -----

	private static final class ChessBrain implements Brain {
		@Override
		public void tick(Bot bot) {
			ChessSession s = (ChessSession) bot.session;
			bot.acceptRematch(s.isOver(), s.iWantRematch(), s.theyWantRematch(), s.myWins() + ":" + s.theirWins() + ":" + s.draws(), s::requestRematch);
			if (s.isOver()) return;
			if (s.theyOfferedDraw()) {
				var pos = s.position().copy();
				int color = s.myColor();
				bot.want("draw" + s.sanMoves().size(), bot.thinkTime(800, 1500), () -> {
					int eval = ChessAi.evaluate(pos) * color;
					// take a draw only when behind
					return eval < -150 ? s::acceptDraw : s::declineDraw;
				});
				return;
			}
			if (!s.isMyTurn()) return;
			var pos = s.position().copy();
			List<String> history = s.historyCopy();
			int level = bot.level;
			Random rnd = bot.rnd;
			bot.want("move" + s.roundStartedAt() + ":" + s.sanMoves().size(), bot.thinkTime(400, 900), () -> {
				var m = ChessAi.best(pos, history, level, rnd);
				if (m == null) return null;
				return () -> s.play(m.from(), m.to(), m.promo());
			});
		}
	}

	// ----- Wordweave -----

	private static final class WordweaveBrain implements Brain {
		@Override
		public void tick(Bot bot) {
			WordweaveSession s = (WordweaveSession) bot.session;
			bot.acceptRematch(s.phase() == WordweaveSession.Phase.OVER, s.iWantRematch(), s.othersWantRematch(), s.overAt(), s::requestRematch);
			if (!s.isMyTurn()) return;
			char[] board = s.boardCopy();
			boolean[] blanks = s.blanksCopy();
			List<Character> rack = new ArrayList<>(s.myRack());
			boolean canSwap = s.canSwap();
			int level = bot.level;
			Random rnd = bot.rnd;
			bot.want("move" + s.rackVersion() + ":" + s.lastMoveAt(), bot.thinkTime(1200, 2400), () -> {
				var move = WordweaveAi.choose(board, blanks, rack, level, rnd);
				if (move != null) {
					return () -> {
						String err = s.play(move);
						if (err != null && !err.isEmpty()) {
							MinigamesClient.LOGGER.warn("Minigames: the computer's word was refused: {}", err);
							s.pass();
						}
					};
				}
				if (canSwap) {
					List<Integer> idx = WordweaveAi.swapIndices(rack, level);
					return () -> s.swap(idx);
				}
				return s::pass;
			});
		}
	}
}
