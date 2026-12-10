package dev.minigames.ui;

import java.util.List;
import java.util.function.IntFunction;

import dev.minigames.Leaderboards;
import dev.minigames.MinigamesClient;
import dev.minigames.MinigamesState;
import dev.minigames.Stats;
import net.minecraft.client.gui.Font;
import dev.minigames.mc.Gfx;

/** Draws a solo game's high score table (Updraft, Snake), or why it can't be shown. */
public final class LeaderboardPanel {
	private static final int GOLD = 0xFFFFD166, SILVER = 0xFFC9D1DC, BRONZE = 0xFFE0A070;

	private LeaderboardPanel() {
	}

	/**
	 * The table with its status: offline, waiting, needs the updated relay, or the top {@code top}
	 * rows plus my own row when I'm further down. Returns the height used.
	 */
	public static int draw(Gfx g, Font font, String game, int x, int y, int w, int top, int rowH, boolean showWhen, int localBest) {
		return draw(g, font, game, x, y, w, top, rowH, showWhen, localBest, UpdraftScreen.ACCENT);
	}

	/** Like {@link #draw}, with my own row tinted in the game's accent. */
	public static int draw(Gfx g, Font font, String game, int x, int y, int w, int top, int rowH, boolean showWhen, int localBest,
			int accent) {
		Leaderboards lb = MinigamesClient.state().leaderboards();
		lb.ensure(game);
		switch (lb.status(game)) {
			case OFFLINE -> {
				return message(g, font, x, y, w, "Offline", "Your best on this computer: " + localBest);
			}
			case LOADING -> {
				String dots = ".".repeat((int) ((MinigamesClient.now() / 350) % 4));
				return message(g, font, x, y, w, "Loading" + dots, null);
			}
			case NEEDS_RELAY -> {
				return message(g, font, x, y, w, "Leaderboard needs the updated relay", "Your best on this computer: " + localBest);
			}
			default -> {
				Leaderboards.Board b = lb.board(game);
				if (b.entries().isEmpty()) return message(g, font, x, y, w, "No scores yet", "Finish a run to take #1");
				return rows(g, font, b, x, y, w, top, rowH, showWhen, String::valueOf, accent);
			}
		}
	}

	/** Just the rows of a table that has arrived (nothing drawn otherwise). Returns the height used. */
	public static int rows(Gfx g, Font font, Leaderboards.Board b, int x, int y, int w, int top, int rowH, boolean showWhen) {
		return rows(g, font, b, x, y, w, top, rowH, showWhen, String::valueOf, UpdraftScreen.ACCENT);
	}

	/** The rows with each value written by fmt (for example a time) and my row tinted with accent. */
	public static int rows(Gfx g, Font font, Leaderboards.Board b, int x, int y, int w, int top, int rowH, boolean showWhen,
			IntFunction<String> fmt, int accent) {
		return rows(g, font, b, x, y, w, top, rowH, showWhen, fmt, accent, null);
	}

	/** Same, and with a screen given, clicking a row opens that player's profile card. */
	public static int rows(Gfx g, Font font, Leaderboards.Board b, int x, int y, int w, int top, int rowH, boolean showWhen,
			IntFunction<String> fmt, int accent, UiScreen clicks) {
		if (b == null || top <= 0) return 0;
		String me = MinigamesState.myName();
		List<Leaderboards.Entry> entries = b.entries();
		int shown = Math.min(top, entries.size());
		boolean meShown = false;
		for (int i = 0; i < shown; i++) meShown |= entries.get(i).name().equalsIgnoreCase(me);
		boolean extra = !meShown && b.youRank() > shown;
		int extraY = y + shown * rowH + 3;
		int textDy = (rowH - 8) / 2;

		// highlight behind my row, in one element
		Theme.beginBatch();
		for (int i = 0; i < shown; i++) {
			if (entries.get(i).name().equalsIgnoreCase(me)) Theme.roundRect(g, x - 2, y + i * rowH, w + 4, rowH, 3, Theme.alpha(accent, 0.22f));
		}
		if (extra) {
			Theme.roundRect(g, x + w / 2 - 6, extraY - 2, 12, 1, 0, Theme.SURFACE_EDGE);
			Theme.roundRect(g, x - 2, extraY, w + 4, rowH, 3, Theme.alpha(accent, 0.22f));
		}
		Theme.endBatch(g);

		for (int i = 0; i < shown; i++) {
			Leaderboards.Entry e = entries.get(i);
			row(g, font, e.rank(), e.name(), fmt.apply(e.score()), e.at(), x, y + i * rowH + textDy, w, showWhen, e.name().equalsIgnoreCase(me));
			if (clicks != null) {
				String who = e.name();
				clicks.clickable(x - 2, y + i * rowH, w + 4, rowH, () -> ProfileScreen.open(who));
			}
		}
		int h = shown * rowH;
		if (extra) {
			row(g, font, b.youRank(), me, fmt.apply(b.youScore()), 0, x, extraY + textDy, w, false, true);
			h += 3 + rowH;
		}
		return h;
	}

	private static void row(Gfx g, Font font, int rank, String name, String s, long at, int x, int y, int w, boolean showWhen, boolean me) {
		int rankColor = rank == 1 ? GOLD : rank == 2 ? SILVER : rank == 3 ? BRONZE : Theme.TEXT_FAINT;
		String r = "#" + rank;
		Theme.text(g, font, r, x, y, rankColor);
		int sw = font.width(s);
		Theme.text(g, font, s, x + w - sw, y, me ? Theme.TEXT : Theme.TEXT);
		int nameX = x + Math.max(18, font.width(r) + 5);
		int right = x + w - sw - 6;
		if (showWhen && at > 0) {
			String when = Stats.ago(at);
			int ww = font.width(when);
			if (right - ww - 8 - nameX > 40) {
				Theme.text(g, font, when, right - ww, y, Theme.TEXT_FAINT);
				right -= ww + 10;
			}
		}
		Theme.text(g, font, Theme.fit(font, name, right - nameX), nameX, y, me ? Theme.TEXT : Theme.TEXT_DIM);
	}

	/** Seconds as "2h 05m", "4m 12s" or "42s". */
	public static String time(long seconds) {
		seconds = Math.max(0, seconds);
		if (seconds >= 3600) return (seconds / 3600) + "h " + String.format("%02dm", (seconds % 3600) / 60);
		if (seconds >= 60) return (seconds / 60) + "m " + String.format("%02ds", seconds % 60);
		return seconds + "s";
	}

	static int message(Gfx g, Font font, int x, int y, int w, String main, String sub) {
		List<String> lines = Theme.wrap(font, main, w, 2);
		int ly = y;
		for (String l : lines) {
			Theme.text(g, font, l, x, ly, Theme.TEXT_DIM);
			ly += 10;
		}
		if (sub != null) {
			for (String l : Theme.wrap(font, sub, w, 2)) {
				Theme.text(g, font, l, x, ly + 2, Theme.TEXT_FAINT);
				ly += 10;
			}
			ly += 2;
		}
		return ly - y;
	}
}
