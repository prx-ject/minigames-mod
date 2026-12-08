package dev.minigames.game;

import java.util.HashSet;
import java.util.Random;
import java.util.Set;

import dev.minigames.game.SnakeSim.Dir;
import dev.minigames.game.SnakeSim.Phase;

/**
 * Headless checks of Snake's rules: no reversing, input buffering, walls, self collisions, growth and
 * the speed curve (no Minecraft needed). Run with {@code gradlew snakeSimTest}.
 */
public final class SnakeSimTest {
	private static int fails;

	private static void check(boolean ok, String what) {
		System.out.println((ok ? "PASS  " : "FAIL  ") + what);
		if (!ok) fails++;
	}

	private static int x(int cell) {
		return cell % SnakeSim.COLS;
	}

	private static int y(int cell) {
		return cell / SnakeSim.COLS;
	}

	private static int cell(int x, int y) {
		return y * SnakeSim.COLS + x;
	}

	public static void main(String[] args) {
		// 1. nothing moves before the first key
		SnakeSim s = new SnakeSim(1);
		int head = s.head();
		check(s.advance(5) == 0 && s.head() == head && s.phase() == Phase.READY, "waits in READY until the first key");
		check(s.length() == SnakeSim.START_LENGTH && !s.occupied(s.food()), "starts 3 long with the pellet on a free cell");

		// 2. the first key starts it; a key straight backwards starts it the way it faces
		s = new SnakeSim(1);
		check(s.turn(Dir.LEFT) && s.phase() == Phase.RUNNING && s.dir() == Dir.RIGHT, "pressing backwards first starts the run facing forward");
		s.step();
		check(x(s.head()) == x(head) + 1 && y(s.head()) == y(head), "moves one cell per tick");

		// 3. no reversing into yourself
		s = new SnakeSim(2);
		s.turn(Dir.RIGHT);
		check(!s.turn(Dir.LEFT), "a turn straight back is ignored");
		check(!s.turn(Dir.RIGHT), "a turn the way it's already going is ignored");
		s.step();
		check(s.dir() == Dir.RIGHT && s.phase() == Phase.RUNNING, "still going right after a refused reverse");
		// a quick up-then-left between ticks: "left" is checked against the queued "up", not the current way
		check(s.turn(Dir.UP) && s.turn(Dir.LEFT), "up then left queue up between two ticks");
		check(!s.turn(Dir.RIGHT), "right after the queued left is refused (it would reverse)");
		int h0 = s.head();
		s.step();
		check(s.head() == h0 - SnakeSim.COLS && s.dir() == Dir.UP, "first tick takes the first buffered turn (up)");
		s.step();
		check(s.head() == h0 - SnakeSim.COLS - 1 && s.dir() == Dir.LEFT, "second tick takes the second (left): no turn is lost");
		check(s.phase() == Phase.RUNNING, "the quick U-turn didn't crash into the neck");
		// the buffer holds at most BUFFER turns
		s = new SnakeSim(3);
		s.turn(Dir.RIGHT);
		boolean a = s.turn(Dir.UP), b = s.turn(Dir.LEFT), c = s.turn(Dir.DOWN), d = s.turn(Dir.RIGHT);
		check(a && b && c && !d && s.queued() == SnakeSim.BUFFER, "the turn buffer holds " + SnakeSim.BUFFER + " turns");

		// 4. walls
		s = new SnakeSim(4);
		s.placeFood(cell(0, 0));
		s.turn(Dir.RIGHT);
		int steps = 0;
		while (s.phase() == Phase.RUNNING && steps < 1000) {
			s.step();
			steps++;
		}
		int expected = SnakeSim.COLS - x(head);
		check(s.phase() == Phase.DEAD && steps == expected, "hits the right wall after " + steps + " ticks (expected " + expected + ")");
		check(x(s.head()) == SnakeSim.COLS - 1 && s.score() == 0, "the crash leaves the head at the edge, score 0");
		for (Dir dir : new Dir[] {Dir.UP, Dir.DOWN, Dir.LEFT}) {
			SnakeSim t = new SnakeSim(5);
			t.placeFood(cell(SnakeSim.COLS - 1, SnakeSim.ROWS - 1));
			t.turn(Dir.RIGHT);
			t.step();
			t.turn(dir == Dir.LEFT ? Dir.UP : dir);
			if (dir == Dir.LEFT) {
				t.step();
				t.turn(Dir.LEFT);
			}
			int n = 0;
			while (t.phase() == Phase.RUNNING && n < 1000) {
				t.step();
				n++;
			}
			int hx = x(t.head()), hy = y(t.head());
			boolean edge = switch (dir) {
				case UP -> hy == 0;
				case DOWN -> hy == SnakeSim.ROWS - 1;
				default -> hx == 0;
			};
			check(t.phase() == Phase.DEAD && edge, "going " + dir.name().toLowerCase() + " ends the run at that wall");
		}

		// 5. growth: a pellet adds one cell and one point
		s = new SnakeSim(6);
		s.turn(Dir.RIGHT);
		s.placeFood(s.head() + 1);
		s.step();
		check(s.score() == 1 && s.length() == SnakeSim.START_LENGTH + 1 && s.tailStayed(), "eating grows the snake by one and scores 1");
		check(s.food() >= 0 && !s.occupied(s.food()), "a new pellet appears on a free cell");
		s.step();
		check(s.length() == SnakeSim.START_LENGTH + 1 && !s.tailStayed(), "then it moves on at its new length");

		// 6. self collision: 5 long, up-left-down runs into its own body
		s = grownSnake(7, 5);
		s.turn(Dir.UP);
		s.step();
		s.turn(Dir.LEFT);
		s.step();
		s.turn(Dir.DOWN);
		s.step();
		check(s.phase() == Phase.DEAD, "a 5-long snake turning up, left, down bites itself");
		// 4 long: the same loop only chases its own tail, which moves away in time
		s = grownSnake(8, 4);
		s.turn(Dir.UP);
		s.step();
		s.turn(Dir.LEFT);
		s.step();
		s.turn(Dir.DOWN);
		s.step();
		check(s.phase() == Phase.RUNNING, "a 4-long snake can chase its own tail into the cell it leaves");

		// 7. turns and time do nothing after the crash
		s = new SnakeSim(9);
		s.turn(Dir.UP);
		while (s.phase() == Phase.RUNNING) s.step();
		int deadHead = s.head(), deadScore = s.score();
		check(!s.turn(Dir.LEFT) && s.advance(3) == 0 && s.head() == deadHead && s.score() == deadScore, "nothing changes after the crash");

		// 8. speed curve
		boolean mono = true;
		for (int i = 1; i < 200; i++) mono &= SnakeSim.interval(i) <= SnakeSim.interval(i - 1);
		check(SnakeSim.interval(0) == SnakeSim.START_INTERVAL, "starts at " + SnakeSim.START_INTERVAL + " s per tick");
		check(mono && SnakeSim.interval(1) < SnakeSim.interval(0), "every pellet makes it a little faster (never slower)");
		check(SnakeSim.interval(10_000) == SnakeSim.MIN_INTERVAL, "the speed tops out at " + SnakeSim.MIN_INTERVAL + " s per tick");
		int cap = (int) Math.ceil((SnakeSim.START_INTERVAL - SnakeSim.MIN_INTERVAL) / SnakeSim.INTERVAL_PER_FOOD);
		System.out.printf("      interval: %.4f at 0, %.4f at 10, %.4f at 20, top speed from %d pellets%n", SnakeSim.interval(0), SnakeSim.interval(10),
				SnakeSim.interval(20), cap);
		s = new SnakeSim(10);
		s.turn(Dir.RIGHT);
		int ticks = 0;
		for (int i = 0; i < 10; i++) ticks += s.advance(0.1); // one second in 100 ms frames
		check(ticks == (int) Math.floor(1.0 / SnakeSim.START_INTERVAL + 1e-9), "1 s of play is " + ticks + " ticks at the start speed");
		s = new SnakeSim(11);
		s.turn(Dir.RIGHT);
		check(s.advance(5.0) <= (int) Math.ceil(0.25 / SnakeSim.START_INTERVAL), "a 5 s lag spike runs at most 0.25 s of ticks");

		// 9. frame-rate independence: the same key presses give the same run at 30, 60, 144 and uneven FPS
		double[] fps = {30, 60, 144, 0};
		String[] ends = new String[fps.length];
		for (int k = 0; k < fps.length; k++) {
			SnakeSim t = new SnakeSim(42);
			Random jitter = new Random(3);
			t.turn(Dir.RIGHT);
			while (t.phase() == Phase.RUNNING && t.ticks() < 400) {
				double dt = fps[k] > 0 ? 1 / fps[k] : 0.004 + jitter.nextDouble() * 0.03;
				double left = dt;
				while (left > 1e-12 && t.phase() == Phase.RUNNING && t.ticks() < 400) {
					double part = Math.min(left, SnakeSim.MIN_INTERVAL / 3);
					long before = t.ticks();
					t.advance(part);
					if (t.ticks() != before) autopilot(t);
					left -= part;
				}
			}
			ends[k] = t.phase() + " " + t.ticks() + " " + t.score() + " " + t.head();
		}
		System.out.println("      " + String.join(" | ", ends));
		check(ends[0].equals(ends[1]) && ends[1].equals(ends[2]) && ends[2].equals(ends[3]), "the same presses end the same way at any frame rate");

		// 10. a greedy autopilot on many seeds: pellets never land on the snake, the snake never overlaps itself
		boolean clean = true;
		int bestScore = 0;
		for (long seed = 0; seed < 100; seed++) {
			SnakeSim t = new SnakeSim(seed);
			t.turn(Dir.RIGHT);
			int n = 0;
			while (t.phase() == Phase.RUNNING && n++ < 5000) {
				autopilot(t);
				t.step();
				Set<Integer> seen = new HashSet<>(t.body());
				if (seen.size() != t.length()) clean = false;
				if (t.phase() == Phase.RUNNING && (t.food() < 0 || seen.contains(t.food()))) clean = false;
			}
			bestScore = Math.max(bestScore, t.score());
		}
		check(clean, "over 100 runs: pellets never spawn on the snake and it never overlaps itself (best " + bestScore + ")");
		check(bestScore >= 10, "the autopilot can eat and grow (best " + bestScore + ")");

		System.out.println(fails == 0 ? "ALL PASSED" : fails + " FAILED");
		System.exit(fails == 0 ? 0 : 1);
	}

	/** A snake of the given length heading right with room around it. */
	private static SnakeSim grownSnake(long seed, int length) {
		SnakeSim s = new SnakeSim(seed);
		s.turn(Dir.RIGHT);
		while (s.length() < length) {
			s.placeFood(s.head() + 1);
			s.step();
		}
		s.placeFood(cell(0, 0));
		return s;
	}

	/** Heads for the pellet, avoiding walls and its own body where it can. */
	private static void autopilot(SnakeSim t) {
		if (t.phase() != Phase.RUNNING) return;
		int h = t.head(), f = t.food();
		Dir best = null;
		int bestDist = Integer.MAX_VALUE;
		for (Dir d : Dir.values()) {
			if (d == t.queuedDir().opposite()) continue;
			int nx = x(h) + d.dx, ny = y(h) + d.dy;
			if (nx < 0 || ny < 0 || nx >= SnakeSim.COLS || ny >= SnakeSim.ROWS) continue;
			int c = cell(nx, ny);
			if (t.occupied(c) && c != t.body().get(t.length() - 1)) continue;
			int dist = f < 0 ? 0 : Math.abs(x(f) - nx) + Math.abs(y(f) - ny);
			if (dist < bestDist) {
				bestDist = dist;
				best = d;
			}
		}
		if (best != null && best != t.queuedDir()) t.turn(best);
	}
}
