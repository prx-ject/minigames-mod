package dev.minigames.game;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;

/**
 * Snake's rules, with no Minecraft code so it can be tested on its own.
 *
 * <p>The board is {@link #COLS} x {@link #ROWS} cells; a cell is {@code y * COLS + x}. The snake moves
 * one cell per tick. A tick lasts {@link #interval(int)} seconds, a little shorter for every pellet
 * eaten. Turns are buffered (up to {@link #BUFFER}) so two quick key presses between ticks both count,
 * and a turn straight back into the snake's own neck is ignored. {@link #alpha()} tells the renderer
 * how far it is between the last two ticks for smooth drawing.
 */
public final class SnakeSim {
	public enum Phase { READY, RUNNING, DEAD }

	public enum Dir {
		UP(0, -1), DOWN(0, 1), LEFT(-1, 0), RIGHT(1, 0);

		public final int dx, dy;

		Dir(int dx, int dy) {
			this.dx = dx;
			this.dy = dy;
		}

		public Dir opposite() {
			return switch (this) {
				case UP -> DOWN;
				case DOWN -> UP;
				case LEFT -> RIGHT;
				case RIGHT -> LEFT;
			};
		}
	}

	public static final int COLS = 24, ROWS = 16;
	public static final int START_LENGTH = 3;
	/** Seconds per tick at the start, how much faster each pellet makes it, and the fastest it gets. */
	public static final double START_INTERVAL = 0.14, INTERVAL_PER_FOOD = 0.0025, MIN_INTERVAL = 0.065;
	/** Most turns waiting for the next ticks. */
	public static final int BUFFER = 3;

	private final Random random;
	/** Head first. */
	private final List<Integer> body = new ArrayList<>();
	/** The body before the last tick, for drawing in between. */
	private final List<Integer> prevBody = new ArrayList<>();
	private final boolean[] occupied = new boolean[COLS * ROWS];
	private final ArrayDeque<Dir> queue = new ArrayDeque<>();
	private Dir dir = Dir.RIGHT;
	private Phase phase = Phase.READY;
	private int food = -1;
	private int score;
	private int grow;
	private boolean tailStayed;
	private boolean ateThisStep;
	private boolean filled;
	private long ticks;
	private double acc;

	public SnakeSim(long seed) {
		random = new Random(seed);
		int y = ROWS / 2, x = COLS / 2 - 3;
		for (int i = 0; i < START_LENGTH; i++) {
			int c = y * COLS + x - i;
			body.add(c);
			occupied[c] = true;
		}
		prevBody.addAll(body);
		spawnFood();
	}

	// ----- input and time -----

	/**
	 * Asks to turn. The first press starts the run (a press straight backwards then just starts it
	 * going the way it faces). Returns false when the turn was ignored: a reverse, the same way as
	 * already queued, a full buffer, or after the crash.
	 */
	public boolean turn(Dir d) {
		if (phase == Phase.DEAD || d == null) return false;
		if (phase == Phase.READY) {
			phase = Phase.RUNNING;
			acc = 0;
			if (d != dir.opposite()) dir = d;
			return true;
		}
		Dir last = queue.isEmpty() ? dir : queue.peekLast();
		if (d == last || d == last.opposite() || queue.size() >= BUFFER) return false;
		queue.add(d);
		return true;
	}

	/** Adds real time (seconds) and runs every tick that's due. Returns the number of ticks run. */
	public int advance(double seconds) {
		if (phase != Phase.RUNNING) return 0;
		acc += Math.max(0, Math.min(0.25, seconds));
		int n = 0;
		while (phase == Phase.RUNNING && acc >= interval()) {
			acc -= interval();
			step();
			n++;
		}
		if (phase != Phase.RUNNING) acc = 0;
		return n;
	}

	/** One tick: the snake moves one cell. */
	public void step() {
		ateThisStep = false;
		prevBody.clear();
		prevBody.addAll(body);
		tailStayed = true;
		if (phase != Phase.RUNNING) return;
		ticks++;
		if (!queue.isEmpty()) dir = queue.poll();
		int head = body.get(0);
		int nx = head % COLS + dir.dx, ny = head / COLS + dir.dy;
		if (nx < 0 || ny < 0 || nx >= COLS || ny >= ROWS) {
			die();
			return;
		}
		int next = ny * COLS + nx;
		boolean eating = next == food;
		if (eating) grow++;
		boolean tailMoves = grow == 0;
		int tail = body.get(body.size() - 1);
		if (occupied[next] && !(tailMoves && next == tail)) {
			die();
			return;
		}
		if (tailMoves) {
			body.remove(body.size() - 1);
			occupied[tail] = false;
		} else {
			grow--;
		}
		tailStayed = !tailMoves;
		body.add(0, next);
		occupied[next] = true;
		if (eating) {
			score++;
			ateThisStep = true;
			spawnFood();
			if (food < 0) {
				// the board is full: nothing left to eat
				filled = true;
				die();
			}
		}
	}

	private void die() {
		phase = Phase.DEAD;
		queue.clear();
		prevBody.clear();
		prevBody.addAll(body);
		tailStayed = true;
		acc = 0;
	}

	private void spawnFood() {
		int free = COLS * ROWS - body.size();
		if (free <= 0) {
			food = -1;
			return;
		}
		int pick = random.nextInt(free);
		for (int c = 0; c < occupied.length; c++) {
			if (occupied[c]) continue;
			if (pick-- == 0) {
				food = c;
				return;
			}
		}
		food = -1;
	}

	/** Seconds per tick after eating {@code eaten} pellets. */
	public static double interval(int eaten) {
		return Math.max(MIN_INTERVAL, START_INTERVAL - INTERVAL_PER_FOOD * eaten);
	}

	public double interval() {
		return interval(score);
	}

	// ----- read by the screen and tests -----

	public Phase phase() {
		return phase;
	}

	public int score() {
		return score;
	}

	public int length() {
		return body.size();
	}

	/** Cells of the snake, head first. */
	public List<Integer> body() {
		return Collections.unmodifiableList(body);
	}

	/** The body before the last tick, head first. */
	public List<Integer> prevBody() {
		return Collections.unmodifiableList(prevBody);
	}

	/** True when the tail didn't move on the last tick (the snake grew). */
	public boolean tailStayed() {
		return tailStayed;
	}

	public int head() {
		return body.get(0);
	}

	public int food() {
		return food;
	}

	public Dir dir() {
		return dir;
	}

	/** The way the snake will face after the turns still waiting. */
	public Dir queuedDir() {
		return queue.isEmpty() ? dir : queue.peekLast();
	}

	public int queued() {
		return queue.size();
	}

	public long ticks() {
		return ticks;
	}

	public boolean ateThisStep() {
		return ateThisStep;
	}

	/** True when the run ended because the snake filled the whole board. */
	public boolean filled() {
		return filled;
	}

	public boolean occupied(int cell) {
		return occupied[cell];
	}

	/** How far between the previous and the current tick the screen is, 0..1. */
	public double alpha() {
		return phase == Phase.RUNNING ? Math.min(1, acc / interval()) : 0;
	}

	/** For tests: puts the pellet on a free cell. */
	void placeFood(int cell) {
		if (cell >= 0 && cell < occupied.length && !occupied[cell]) food = cell;
	}
}
