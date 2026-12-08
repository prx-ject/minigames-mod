package dev.minigames.game;

import dev.minigames.game.UpdraftSim.Gate;
import dev.minigames.game.UpdraftSim.Phase;

/**
 * Headless checks of Updraft's physics, collisions and fairness (no Minecraft needed).
 * Run from minigames-mod after a build:
 * {@code java -cp build/classes/java/main src/test/java/dev/minigames/game/UpdraftSimTest.java}
 */
public final class UpdraftSimTest {
	private static int fails;

	private static void check(boolean ok, String what) {
		System.out.println((ok ? "PASS  " : "FAIL  ") + what);
		if (!ok) fails++;
	}

	public static void main(String[] args) {
		// 1. nothing happens before the first press
		UpdraftSim s = new UpdraftSim(1);
		for (int i = 0; i < 600; i++) s.step();
		check(s.phase() == Phase.READY && s.gates().isEmpty() && s.score() == 0, "waits in READY with no gates until the first press");

		// 2. one press then no input: falls to the floor and dies there, without scoring
		s = new UpdraftSim(2);
		s.lift();
		int steps = 0;
		while (s.phase() == Phase.RUNNING && steps < 10_000) {
			s.step();
			steps++;
		}
		check(s.phase() == Phase.DEAD && s.score() == 0, "falling with no input ends the run with 0 points");
		check(s.y() + UpdraftSim.RADIUS >= UpdraftSim.HEIGHT, "that run ended on the floor (y=" + Math.round(s.y()) + ")");
		check(steps < 120, "falls to the floor in under 2 s (" + steps + " steps)");

		// 3. pressing every step climbs into the ceiling
		s = new UpdraftSim(3);
		s.lift();
		steps = 0;
		while (s.phase() == Phase.RUNNING && steps < 10_000) {
			s.lift();
			s.step();
			steps++;
		}
		check(s.phase() == Phase.DEAD && s.y() - UpdraftSim.RADIUS <= 0, "holding lift ends the run on the ceiling (y=" + Math.round(s.y()) + ")");

		// 4. frame-rate independence: 30, 60, 144 and uneven FPS give the same run
		double[] fps = {30, 60, 144, 0};
		double[] ys = new double[fps.length];
		int[] scores = new int[fps.length];
		long[] ticks = new long[fps.length];
		long[] frames = new long[fps.length];
		for (int k = 0; k < fps.length; k++) {
			UpdraftSim t = new UpdraftSim(42);
			java.util.Random jitter = new java.util.Random(7);
			double time = 0;
			t.lift();
			// 10 seconds of play; the autopilot decides after each physics step, as a player's
			// presses are applied before the next step whatever the frame rate
			while (t.ticks() < 600) {
				double dt = fps[k] > 0 ? 1 / fps[k] : 0.004 + jitter.nextDouble() * 0.03;
				double left = dt;
				while (left > 1e-12 && t.ticks() < 600) {
					double part = Math.min(left, UpdraftSim.STEP / 3);
					long before = t.ticks();
					t.advance(part);
					if (t.ticks() != before) autopilot(t);
					left -= part;
				}
				time += dt;
				frames[k]++;
			}
			ys[k] = t.y();
			scores[k] = t.score();
			ticks[k] = t.ticks();
		}
		System.out.printf("      frames %d %d %d %d | y %.6f %.6f %.6f %.6f | score %d %d %d %d%n", frames[0], frames[1], frames[2], frames[3],
				ys[0], ys[1], ys[2], ys[3], scores[0], scores[1], scores[2], scores[3]);
		boolean same = scores[0] > 3;
		for (int k = 1; k < fps.length; k++) {
			if (ys[k] != ys[0] || scores[k] != scores[0] || ticks[k] != ticks[0]) same = false;
		}
		check(same, "10 s of play at 30, 60, 144 and uneven FPS ends in exactly the same state");

		// 5. pillar collisions
		check(!hitsAt(0), "glider in the middle of a gap is safe");
		check(hitsAt(-1), "glider touching the top pillar crashes");
		check(hitsAt(1), "glider touching the bottom pillar crashes");
		check(UpdraftSim.circleHitsRect(10, 10, 5, 14, 0, 30, 20) && !UpdraftSim.circleHitsRect(10, 10, 5, 16, 0, 30, 20),
				"circle/rectangle test is exact at the edge");

		// 6. fairness: a simple autopilot gets through 150 gates on 200 random seeds
		int worst = Integer.MAX_VALUE;
		long worstSeed = -1;
		double maxShift = 0, minGap = 1e9, maxSpeed = 0;
		for (long seed = 0; seed < 200; seed++) {
			UpdraftSim t = new UpdraftSim(seed);
			t.lift();
			int n = 0;
			while (t.phase() == Phase.RUNNING && t.score() < 150 && n < 200_000) {
				autopilot(t);
				t.step();
				n++;
				for (int i = 1; i < t.gates().size(); i++) {
					maxShift = Math.max(maxShift, Math.abs(t.gates().get(i).gapCenter() - t.gates().get(i - 1).gapCenter()));
				}
				for (Gate g : t.gates()) minGap = Math.min(minGap, g.gapBottom - g.gapTop);
			}
			maxSpeed = Math.max(maxSpeed, t.speed());
			if (t.score() < worst) {
				worst = t.score();
				worstSeed = seed;
			}
		}
		System.out.printf("      worst autopilot run: %d gates (seed %d), max shift %.1f, min gap %.1f, top speed %.1f%n", worst, worstSeed, maxShift,
				minGap, maxSpeed);
		check(worst >= 150, "autopilot clears 150 gates on every seed (every gap can be reached)");
		check(maxShift <= UpdraftSim.MAX_SHIFT + 1e-9 && minGap >= UpdraftSim.MIN_GAP - 1e-9 && maxSpeed <= UpdraftSim.MAX_SPEED + 1e-9,
				"gap size, gap shift and speed stay within their limits");

		// 7. gaps stay away from floor and ceiling
		boolean edges = true;
		for (long seed = 0; seed < 50; seed++) {
			UpdraftSim t = new UpdraftSim(seed);
			t.lift();
			for (int i = 0; i < 3000 && t.phase() == Phase.RUNNING; i++) {
				if (t.y() > UpdraftSim.HEIGHT / 2 && t.vy() > 0) t.lift();
				t.step();
				for (Gate g : t.gates()) {
					if (g.gapTop < UpdraftSim.EDGE_MARGIN - 1e-9 || g.gapBottom > UpdraftSim.HEIGHT - UpdraftSim.EDGE_MARGIN + 1e-9) edges = false;
				}
			}
		}
		check(edges, "gaps keep their margin from floor and ceiling");

		// 8. lift does nothing after a crash
		s = new UpdraftSim(5);
		s.lift();
		while (s.phase() == Phase.RUNNING) s.step();
		double deadY = s.y();
		int deadScore = s.score();
		s.lift();
		for (int i = 0; i < 30; i++) s.step();
		check(s.phase() == Phase.DEAD && s.y() == deadY && s.score() == deadScore, "pressing after a crash changes nothing");

		// 9. a huge frame (a lag spike) is capped instead of teleporting through gates
		s = new UpdraftSim(6);
		s.lift();
		int n = s.advance(5.0);
		check(n <= 16, "one 5 s frame runs at most 0.25 s of physics (" + n + " steps)");

		System.out.println(fails == 0 ? "ALL PASSED" : fails + " FAILED");
		System.exit(fails == 0 ? 0 : 1);
	}

	/** A simple player: lifts when it sinks below a point just above the next gap's bottom edge. */
	private static void autopilot(UpdraftSim t) {
		if (t.phase() != Phase.RUNNING) return;
		Gate next = null;
		for (Gate g : t.gates()) {
			if (g.x + UpdraftSim.PILLAR_W + UpdraftSim.RADIUS > UpdraftSim.GLIDER_X) {
				next = g;
				break;
			}
		}
		double target = next == null ? UpdraftSim.HEIGHT / 2 : next.gapBottom - 14;
		if (t.y() > target && t.vy() > 40) t.lift();
	}

	/** Puts the first gate on the glider and asks whether a glider at the gap's middle (0), top edge (-1) or bottom edge (1) crashes. */
	private static boolean hitsAt(int where) {
		UpdraftSim t = new UpdraftSim(9);
		t.lift();
		Gate g = t.gates().get(0);
		g.x = UpdraftSim.GLIDER_X - UpdraftSim.PILLAR_W / 2;
		double gy = where < 0 ? g.gapTop + UpdraftSim.RADIUS - 1 : where > 0 ? g.gapBottom - UpdraftSim.RADIUS + 1 : g.gapCenter();
		return t.hits(gy);
	}
}
