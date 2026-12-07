package dev.minigames.game;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * Updraft's rules and physics, with no Minecraft code so it can be tested on its own.
 *
 * <p>The field is {@link #WIDTH} x {@link #HEIGHT} units, y grows downward. The glider stays at
 * {@link #GLIDER_X} while light gates scroll in from the right. Physics runs in fixed steps of
 * {@link #STEP} seconds, so the game plays the same at any frame rate; {@link #alpha()} tells the
 * renderer how far it is between the last two steps for smooth drawing.
 */
public final class UpdraftSim {
	public enum Phase { READY, RUNNING, DEAD }

	public static final double STEP = 1.0 / 60.0;
	public static final double WIDTH = 300, HEIGHT = 200;
	public static final double GLIDER_X = 80;
	/** Collision radius: a little smaller than the drawn glider, so near misses count as misses. */
	public static final double RADIUS = 5;
	public static final double GRAVITY = 820;
	public static final double LIFT = -250;
	public static final double MAX_FALL = 380;
	public static final double PILLAR_W = 28;
	/** Distance between the starts of two gates. */
	public static final double SPACING = 160;
	public static final double START_SPEED = 90, SPEED_PER_GATE = 2.5, MAX_SPEED = 160;
	public static final double START_GAP = 78, GAP_PER_GATE = 1, MIN_GAP = 56;
	/** Gaps never come closer than this to the floor or ceiling. */
	public static final double EDGE_MARGIN = 22;
	/** Most a gap's centre moves from one gate to the next, so every gate can be reached. */
	public static final double MAX_SHIFT = 75;
	public static final double FIRST_GATE_X = 260;

	/** One gate: two pillars with a gap between gapTop and gapBottom. */
	public static final class Gate {
		public double x, prevX;
		public final double gapTop, gapBottom;
		public boolean passed;

		Gate(double x, double gapCenter, double gapSize) {
			this.x = this.prevX = x;
			this.gapTop = gapCenter - gapSize / 2;
			this.gapBottom = gapCenter + gapSize / 2;
		}

		public double gapCenter() {
			return (gapTop + gapBottom) / 2;
		}
	}

	private final Random random;
	private final List<Gate> gates = new ArrayList<>();
	private Phase phase = Phase.READY;
	private double y = HEIGHT * 0.45, prevY = y, vy;
	private double speed = START_SPEED;
	private double distance, prevDistance;
	private int score;
	private int spawned;
	private long ticks;
	private double acc;
	private boolean scoredThisStep;

	public UpdraftSim(long seed) {
		random = new Random(seed);
	}

	// ----- input and time -----

	/** Space / click: starts the run on the first press, then lifts the glider. Ignored once dead. */
	public void lift() {
		if (phase == Phase.DEAD) return;
		if (phase == Phase.READY) {
			phase = Phase.RUNNING;
			spawnGate(FIRST_GATE_X);
		}
		vy = LIFT;
	}

	/** Adds real time (seconds) and runs as many fixed steps as are due. Returns the number of steps run. */
	public int advance(double seconds) {
		acc += Math.max(0, Math.min(0.25, seconds));
		int n = 0;
		while (acc >= STEP) {
			acc -= STEP;
			step();
			n++;
		}
		return n;
	}

	/** One fixed physics step. */
	public void step() {
		ticks++;
		prevY = y;
		prevDistance = distance;
		scoredThisStep = false;
		for (Gate g : gates) g.prevX = g.x;
		switch (phase) {
			case READY -> {
				// gentle bob while waiting for the first press
				y = HEIGHT * 0.45 + Math.sin(ticks * STEP * 3.2) * 4;
				distance += START_SPEED * 0.35 * STEP;
			}
			case RUNNING -> runStep();
			case DEAD -> {
			}
		}
	}

	private void runStep() {
		vy = Math.min(MAX_FALL, vy + GRAVITY * STEP);
		y += vy * STEP;
		double dx = speed * STEP;
		distance += dx;
		for (Gate g : gates) g.x -= dx;
		gates.removeIf(g -> g.x + PILLAR_W < -20);
		Gate last = gates.isEmpty() ? null : gates.get(gates.size() - 1);
		if (last == null || last.x <= WIDTH + 20 - SPACING) spawnGate(last == null ? WIDTH + 20 : last.x + SPACING);

		for (Gate g : gates) {
			if (!g.passed && g.x + PILLAR_W / 2 < GLIDER_X) {
				g.passed = true;
				score++;
				scoredThisStep = true;
				speed = Math.min(MAX_SPEED, START_SPEED + SPEED_PER_GATE * score);
			}
		}
		if (hits(y)) {
			phase = Phase.DEAD;
			vy = 0;
		}
	}

	/** True if a glider centred at (GLIDER_X, gy) touches the floor, ceiling or a pillar. */
	boolean hits(double gy) {
		if (gy - RADIUS <= 0 || gy + RADIUS >= HEIGHT) return true;
		for (Gate g : gates) {
			if (circleHitsRect(GLIDER_X, gy, RADIUS, g.x, 0, g.x + PILLAR_W, g.gapTop)) return true;
			if (circleHitsRect(GLIDER_X, gy, RADIUS, g.x, g.gapBottom, g.x + PILLAR_W, HEIGHT)) return true;
		}
		return false;
	}

	static boolean circleHitsRect(double cx, double cy, double r, double x0, double y0, double x1, double y1) {
		if (x1 <= x0 || y1 <= y0) return false;
		double nx = Math.max(x0, Math.min(cx, x1));
		double ny = Math.max(y0, Math.min(cy, y1));
		double dx = cx - nx, dy = cy - ny;
		return dx * dx + dy * dy < r * r;
	}

	private void spawnGate(double x) {
		double gap = gapSize(spawned++);
		double lo = EDGE_MARGIN + gap / 2, hi = HEIGHT - EDGE_MARGIN - gap / 2;
		Gate prev = gates.isEmpty() ? null : gates.get(gates.size() - 1);
		double from = prev == null ? HEIGHT * 0.45 : prev.gapCenter();
		lo = Math.max(lo, from - MAX_SHIFT);
		hi = Math.min(hi, from + MAX_SHIFT);
		if (hi < lo) hi = lo;
		gates.add(new Gate(x, lo + random.nextDouble() * (hi - lo), gap));
	}

	/** Gap size of the n-th gate of a run (0 = the first). */
	public static double gapSize(int n) {
		return Math.max(MIN_GAP, START_GAP - GAP_PER_GATE * n);
	}

	// ----- read by the screen and tests -----

	public Phase phase() {
		return phase;
	}

	public int score() {
		return score;
	}

	public double y() {
		return y;
	}

	public double vy() {
		return vy;
	}

	public double speed() {
		return speed;
	}

	public long ticks() {
		return ticks;
	}

	public List<Gate> gates() {
		return gates;
	}

	/** True if the last step passed a gate (for a sound). */
	public boolean scoredThisStep() {
		return scoredThisStep;
	}

	/** How far between the previous and the current step the screen is, 0..1. */
	public double alpha() {
		return acc / STEP;
	}

	public double drawY(double a) {
		return prevY + (y - prevY) * a;
	}

	public double drawDistance(double a) {
		return prevDistance + (distance - prevDistance) * a;
	}

	public static double drawX(Gate g, double a) {
		return g.prevX + (g.x - g.prevX) * a;
	}

	/** Nose angle in radians (positive = nose down), from the vertical speed. */
	public double tilt() {
		if (phase == Phase.READY) return Math.sin(ticks * STEP * 3.2) * 0.08;
		return Math.max(-0.45, Math.min(1.1, Math.atan2(vy, speed * 1.6)));
	}
}
