package dev.minigames.ai;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import dev.minigames.game.BattleshipSession;

/** Where to shoot. Easy: anywhere. Medium: hunt and target. Hard: where a ship most likely is. */
final class BattleshipAi {
	private static final int N = BattleshipSession.N;

	private BattleshipAi() {
	}

	/**
	 * @param shots    my shots so far (NONE, MISS or HIT per cell)
	 * @param sunk     cells of enemy ships already sunk
	 * @param left     sizes of the enemy ships still afloat
	 */
	static int choose(int[] shots, boolean[] sunk, List<Integer> left, int level, Random rnd) {
		List<Integer> free = new ArrayList<>();
		for (int i = 0; i < N * N; i++) if (shots[i] == BattleshipSession.NONE) free.add(i);
		if (free.isEmpty()) return 0;
		if (level == Bots.EASY) return free.get(rnd.nextInt(free.size()));
		// Medium hunts sensibly but fires a stray shot now and then
		if (level == Bots.MEDIUM) return rnd.nextFloat() < 0.15f ? free.get(rnd.nextInt(free.size())) : hunt(shots, sunk, free, rnd);
		return density(shots, sunk, left, free, rnd);
	}

	private static boolean openHit(int[] shots, boolean[] sunk, int cell) {
		return shots[cell] == BattleshipSession.HIT && !sunk[cell];
	}

	/** Next to a hit that isn't part of a sunk ship (along the line when there are two), else a checkerboard square. */
	private static int hunt(int[] shots, boolean[] sunk, List<Integer> free, Random rnd) {
		List<Integer> line = new ArrayList<>(), near = new ArrayList<>();
		for (int c = 0; c < N * N; c++) {
			if (!openHit(shots, sunk, c)) continue;
			int x = c % N, y = c / N;
			int[][] dirs = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
			for (int[] d : dirs) {
				int nx = x + d[0], ny = y + d[1];
				if (nx < 0 || ny < 0 || nx >= N || ny >= N || shots[ny * N + nx] != BattleshipSession.NONE) continue;
				int bx = x - d[0], by = y - d[1];
				boolean along = bx >= 0 && by >= 0 && bx < N && by < N && openHit(shots, sunk, by * N + bx);
				(along ? line : near).add(ny * N + nx);
			}
		}
		if (!line.isEmpty()) return line.get(rnd.nextInt(line.size()));
		if (!near.isEmpty()) return near.get(rnd.nextInt(near.size()));
		List<Integer> parity = new ArrayList<>();
		for (int c : free) if (((c % N) + (c / N)) % 2 == 0) parity.add(c);
		List<Integer> from = parity.isEmpty() ? free : parity;
		return from.get(rnd.nextInt(from.size()));
	}

	/** Counts every way the remaining ships could lie; cells covering open hits weigh far more. */
	private static int density(int[] shots, boolean[] sunk, List<Integer> left, List<Integer> free, Random rnd) {
		long[] weight = new long[N * N];
		boolean anyOpenHit = false;
		for (int c = 0; c < N * N; c++) anyOpenHit |= openHit(shots, sunk, c);
		for (int size : left) {
			for (int horiz = 0; horiz < 2; horiz++) {
				for (int y = 0; y < N; y++) {
					for (int x = 0; x < N; x++) {
						int ex = x + (horiz == 1 ? size - 1 : 0), ey = y + (horiz == 1 ? 0 : size - 1);
						if (ex >= N || ey >= N) continue;
						boolean ok = true;
						int hits = 0;
						for (int k = 0; k < size && ok; k++) {
							int c = (y + (horiz == 1 ? 0 : k)) * N + x + (horiz == 1 ? k : 0);
							if (shots[c] == BattleshipSession.MISS || sunk[c]) ok = false;
							else if (shots[c] == BattleshipSession.HIT) hits++;
						}
						if (!ok || (anyOpenHit && hits == 0)) continue;
						long w = hits == 0 ? 1 : (long) Math.pow(30, hits);
						for (int k = 0; k < size; k++) {
							int c = (y + (horiz == 1 ? 0 : k)) * N + x + (horiz == 1 ? k : 0);
							if (shots[c] == BattleshipSession.NONE) weight[c] += w;
						}
					}
				}
			}
		}
		long best = -1;
		List<Integer> bests = new ArrayList<>();
		for (int c : free) {
			if (weight[c] > best) {
				best = weight[c];
				bests.clear();
			}
			if (weight[c] == best) bests.add(c);
		}
		return bests.get(rnd.nextInt(bests.size()));
	}
}
