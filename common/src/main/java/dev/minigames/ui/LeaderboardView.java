package dev.minigames.ui;

import java.util.List;
import java.util.function.IntFunction;

import dev.minigames.JamesTime;
import dev.minigames.Leaderboards;
import dev.minigames.MinigamesClient;
import dev.minigames.MinigamesConfig;
import dev.minigames.game.Games;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import dev.minigames.mc.Gfx;

/**
 * The Scoreboard tab's Leaderboard view: one dropdown to pick a board (wins per game, Updraft and Snake high
 * score, James Mode time) and one table under it. The open list is drawn last, over everything else,
 * from {@link #drawMenu}; a click anywhere else or Esc closes it.
 */
final class LeaderboardView {
	enum Kind { WINS, BEST, SECONDS, CHIPS }

	/** One board in the dropdown. group: the list's small heading; item: its row; title: the closed button. */
	record Choice(String board, String group, String item, String title, Kind kind, int accent) {
	}

	private static final int JAMES_ACCENT = 0xFFB388FF;
	/** The relay's chip wallets, richest first (it sends the top 5). */
	static final String CASINO = "casino";
	private static final int CASINO_ACCENT = 0xFFFFC145;
	static final List<Choice> CHOICES = List.of(
			wins("wins_all", "All games", Theme.ACCENT),
			wins("wins_tictactoe", Games.TIC_TAC_TOE.name(), Games.TIC_TAC_TOE.accent()),
			wins("wins_connect4", Games.CONNECT_4.name(), Games.CONNECT_4.accent()),
			wins("wins_rps", Games.ROCK_PAPER_SCISSORS.name(), Games.ROCK_PAPER_SCISSORS.accent()),
			wins("wins_battleship", Games.BATTLESHIP.name(), Games.BATTLESHIP.accent()),
			wins("wins_battleship_team", "Battleship 2v2", Theme.lerp(Games.BATTLESHIP.accent(), 0xFF4FC3F7, 0.45f)),
			wins("wins_chess", Games.CHESS.name(), Games.CHESS.accent()),
			wins("wins_wordweave", Games.WORDWEAVE.name(), Games.WORDWEAVE.accent()),
			wins("wins_blackjack", "Blackjack (hands won)", Games.BLACKJACK.accent()),
			wins("wins_colorburst", Games.COLORBURST.name(), Games.COLORBURST.accent()),
			wins("wins_coinflip", Games.COINFLIP.name(), Games.COINFLIP.accent()),
			new Choice(UpdraftScreen.GAME_ID, "High scores", "Updraft", "Updraft high score", Kind.BEST, UpdraftScreen.ACCENT),
			new Choice(SnakeScreen.GAME_ID, "High scores", "Snake", "Snake high score", Kind.BEST, SnakeScreen.ACCENT),
			new Choice(JamesTime.BOARD, "Time", "James Mode", "James Mode time", Kind.SECONDS, JAMES_ACCENT),
			new Choice(CASINO, "Casino", "Most chips", "Casino: most chips", Kind.CHIPS, CASINO_ACCENT));

	private static Choice wins(String board, String item, int accent) {
		return new Choice(board, "Most wins", item, "Most wins: " + item, Kind.WINS, accent);
	}

	private static final int BTN_H = 18, ROW_H = 12, HEAD_H = 13, ITEM_H = 13, PAD = 6;

	private final UiScreen screen;
	private boolean open;
	private float openAnim;
	/** Set by draw, read by drawMenu: false means the view isn't on screen this frame. */
	private boolean drawnThisFrame;
	private int bx, by, bw;

	LeaderboardView(UiScreen screen) {
		this.screen = screen;
	}

	static Choice selected() {
		String b = MinigamesClient.config().leaderboard;
		for (Choice c : CHOICES) {
			if (c.board().equals(b)) return c;
		}
		return CHOICES.get(0);
	}

	/** The accent of the picked board, for the Opponents | Leaderboard switch. */
	static int accent() {
		return selected().accent();
	}

	/** Closes the list; true if it was open (Esc closes the list before the screen). */
	boolean close() {
		boolean was = open;
		open = false;
		return was;
	}

	/** The card with the dropdown button and the table. */
	void draw(Gfx g, Font font, int x, int y, int w, int h) {
		drawnThisFrame = true;
		Choice c = selected();
		Leaderboards lb = MinigamesClient.state().leaderboards();
		lb.ensureFresh(c.board());
		openAnim = Theme.approach(openAnim, open ? 1 : 0, screen.dt, 18f);

		Theme.card(g, x, y, w, h, 8, Theme.SURFACE, Theme.SURFACE_EDGE);

		// the dropdown button
		int titleW = 0;
		for (Choice ch : CHOICES) titleW = Math.max(titleW, font.width(ch.title()));
		bw = Math.max(40, Math.min(w - 16, Math.max(150, titleW + 38)));
		bx = x + 8;
		by = y + 7;
		float hv = screen.hoverAnim("lb:dropdown", screen.isHovered(bx, by, bw, BTN_H));
		float lit = Math.max(hv, openAnim);
		Theme.beginBatch();
		Theme.card(g, bx, by, bw, BTN_H, 6, Theme.lerp(Theme.PANEL, Theme.SURFACE_HOVER, lit),
				Theme.lerp(Theme.lerp(Theme.SURFACE_EDGE, Theme.EDGE_HOVER, hv), c.accent(), 0.6f * openAnim));
		Theme.dot(g, bx + 10, by + BTN_H / 2, 3, c.accent());
		chevron(g, bx + bw - 14, by + BTN_H / 2, openAnim > 0.5f, Theme.lerp(Theme.TEXT_FAINT, Theme.TEXT, lit));
		Theme.endBatch(g);
		Theme.text(g, font, Theme.fit(font, c.title(), bw - 40), bx + 18, by + 5, Theme.TEXT);
		screen.clickable(bx, by, bw, BTN_H, () -> open = !open);

		// one small line on the right: your own figure on this computer (and Updraft's Play button)
		int right = x + w - 8;
		String mine = null;
		if (c.kind() == Kind.BEST) {
			int pw = 44;
			int best = localBest(c, lb);
			boolean snake = c.board().equals(SnakeScreen.GAME_ID);
			screen.button(g, snake ? "playsnake" : "playupdraft", "Play", right - pw, by + 2, pw, 14, UiScreen.Style.PRIMARY, true,
					() -> dev.minigames.mc.Mc.setScreen(snake ? new SnakeScreen() : new UpdraftScreen()));
			right -= pw + 8;
			mine = "Your best " + best;
		} else if (c.kind() == Kind.SECONDS) {
			mine = "You: " + LeaderboardPanel.time(JamesTime.localSeconds());
		} else if (c.kind() == Kind.CHIPS && MinigamesClient.state().wallet().known()) {
			mine = "You: " + MinigamesClient.state().wallet().chips() + " chips";
		}
		if (mine != null && right - font.width(mine) > bx + bw + 8) {
			Theme.text(g, font, mine, right - font.width(mine), by + 5, Theme.TEXT_DIM);
		}

		// the table
		int tx = x + 10, tw = w - 20;
		int ty = by + BTN_H + 9;
		int bottom = y + h - 6;
		switch (lb.status(c.board())) {
			case OFFLINE -> LeaderboardPanel.message(g, font, tx, ty, tw, "Offline", localLine(c, lb));
			case LOADING -> LeaderboardPanel.message(g, font, tx, ty, tw, "Loading" + ".".repeat((int) ((MinigamesClient.now() / 350) % 4)), null);
			case NEEDS_RELAY -> LeaderboardPanel.message(g, font, tx, ty, tw, "Leaderboard needs the updated relay", localLine(c, lb));
			default -> {
				Leaderboards.Board b = lb.board(c.board());
				if (b == null || b.entries().isEmpty()) {
					LeaderboardPanel.message(g, font, tx, ty, tw, emptyMain(c), emptySub(c));
					return;
				}
				// column headings
				Theme.text(g, font, "#", tx, ty, Theme.TEXT_FAINT);
				Theme.text(g, font, "PLAYER", tx + 18, ty, Theme.TEXT_FAINT);
				String label = valueLabel(c);
				Theme.text(g, font, label, tx + tw - font.width(label), ty, Theme.TEXT_FAINT);
				int rowsY = ty + 12;
				int top = Math.max(1, Math.min(c.kind() == Kind.CHIPS ? 5 : 10, (bottom - rowsY - ROW_H - 3) / ROW_H));
				LeaderboardPanel.rows(g, font, b, tx, rowsY, tw, top, ROW_H, c.kind() == Kind.BEST, format(c), c.accent(), open ? null : screen);
			}
		}
	}

	/** The open list, over everything else. Call after the rest of the screen is drawn. */
	void drawMenu(Gfx g, Font font) {
		if (!drawnThisFrame) {
			// the view isn't showing (another tab): forget the list
			open = false;
			openAnim = 0;
			return;
		}
		drawnThisFrame = false;
		float e = Theme.easeOut(openAnim);
		if (e < 0.02f) return;

		// two columns: every "Most wins" board on the left, high score and time on the right
		int leftW = 0, rightW = 0, leftN = 0;
		for (Choice c : CHOICES) {
			int iw = font.width(c.item()) + 26;
			if (c.kind() == Kind.WINS) {
				leftW = Math.max(leftW, iw);
				leftN++;
			} else {
				rightW = Math.max(rightW, iw);
			}
		}
		leftW = Math.max(leftW, font.width("MOST WINS") + 14);
		rightW = Math.max(rightW, font.width("HIGH SCORES") + 14);
		int menuW = PAD * 2 + leftW + 6 + rightW;
		int menuH = PAD * 2 + HEAD_H + leftN * ITEM_H;
		int[] panel = screen.panelRect();
		int mx = bx, my = by + BTN_H + 3;
		if (mx + menuW > panel[0] + panel[2] - 6) mx = Math.max(panel[0] + 6, panel[0] + panel[2] - 6 - menuW);
		if (my + menuH > panel[1] + panel[3] - 6) my = Math.max(panel[1] + 44, panel[1] + panel[3] - 6 - menuH);

		// lay out the rows
		int n = CHOICES.size();
		int[] ix = new int[n], iy = new int[n], iw = new int[n];
		int[] heads = new int[8]; // x, y pairs for up to four headings
		String[] headText = new String[4];
		int hn = 0;
		int lx = mx + PAD, rx = mx + PAD + leftW + 6;
		int ly = my + PAD, ry = my + PAD;
		String lastGroup = "";
		for (int i = 0; i < n; i++) {
			Choice c = CHOICES.get(i);
			boolean left = c.kind() == Kind.WINS;
			if (!c.group().equals(lastGroup)) {
				lastGroup = c.group();
				if (!left && ry > my + PAD) ry += 4;
				heads[hn * 2] = left ? lx : rx;
				heads[hn * 2 + 1] = left ? ly : ry;
				headText[hn++] = c.group().toUpperCase();
				if (left) ly += HEAD_H;
				else ry += HEAD_H;
			}
			ix[i] = left ? lx : rx;
			iw[i] = left ? leftW : rightW;
			if (left) {
				iy[i] = ly;
				ly += ITEM_H;
			} else {
				iy[i] = ry;
				ry += ITEM_H;
			}
		}

		Choice sel = selected();
		float[] hv = new float[n];
		for (int i = 0; i < n; i++) {
			hv[i] = screen.hoverAnim("lb:item:" + i, open && screen.isHovered(ix[i], iy[i], iw[i], ITEM_H));
		}

		g.nextStratum();
		int visH = Math.max(1, Math.round(menuH * e));
		g.enableScissor(mx - 8, my - 2, mx + menuW + 8, my + visH + 8);
		Theme.beginBatch();
		Theme.shadow(g, mx, my, menuW, menuH, 8, 0.9f * e);
		Theme.card(g, mx, my, menuW, menuH, 8, Theme.SURFACE, Theme.EDGE_HOVER);
		for (int i = 0; i < n; i++) {
			Choice c = CHOICES.get(i);
			if (c == sel) Theme.roundRect(g, ix[i], iy[i], iw[i], ITEM_H, 4, Theme.alpha(c.accent(), 0.24f));
			else if (hv[i] > 0.01f) Theme.roundRect(g, ix[i], iy[i], iw[i], ITEM_H, 4, Theme.alpha(Theme.SURFACE_HOVER, hv[i]));
			Theme.dot(g, ix[i] + 8, iy[i] + ITEM_H / 2, 2, c == sel ? c.accent() : Theme.lerp(c.accent(), Theme.SURFACE, 0.45f));
		}
		Theme.endBatch(g);
		for (int h = 0; h < hn; h++) Theme.text(g, font, headText[h], heads[h * 2] + 4, heads[h * 2 + 1] + 3, Theme.TEXT_FAINT);
		for (int i = 0; i < n; i++) {
			Choice c = CHOICES.get(i);
			int color = c == sel ? Theme.TEXT : Theme.lerp(Theme.TEXT_DIM, Theme.TEXT, hv[i]);
			Theme.text(g, font, Theme.fit(font, c.item(), iw[i] - 18), ix[i] + 15, iy[i] + 3, color);
		}
		g.disableScissor();

		if (!open) return;
		// a click anywhere else closes the list; rows registered after it are matched first
		screen.clickable(-10000, -10000, 30000, 30000, () -> open = false);
		for (int i = 0; i < n; i++) {
			Choice c = CHOICES.get(i);
			screen.clickable(ix[i], iy[i], iw[i], ITEM_H, () -> pick(c));
		}
	}

	private void pick(Choice c) {
		open = false;
		MinigamesConfig cfg = MinigamesClient.config();
		if (!c.board().equals(cfg.leaderboard)) {
			cfg.leaderboard = c.board();
			cfg.save();
		}
		MinigamesClient.state().leaderboards().ensureFresh(c.board());
	}

	/** A small triangle pointing down (or up while open), centred on (cx, cy). Inside a batch. */
	private static void chevron(Gfx g, int cx, int cy, boolean up, int color) {
		for (int i = 0; i < 4; i++) {
			int half = 3 - i;
			int row = up ? cy + 1 - i : cy - 2 + i;
			Theme.roundRect(g, cx - half, row, half * 2 + 1, 1, 0, color);
		}
	}

	/** My best for a high score board: this computer's, or the relay's when that's higher. */
	private static int localBest(Choice c, Leaderboards lb) {
		MinigamesConfig cfg = MinigamesClient.config();
		int best = c.board().equals(SnakeScreen.GAME_ID) ? cfg.snakeBest : cfg.updraftBest;
		Leaderboards.Board b = lb.board(c.board());
		if (b != null && b.youRank() > 0) best = Math.max(best, b.youScore());
		return best;
	}

	private static IntFunction<String> format(Choice c) {
		return c.kind() == Kind.SECONDS ? s -> LeaderboardPanel.time(s) : String::valueOf;
	}

	private static String valueLabel(Choice c) {
		return switch (c.kind()) {
			case BEST -> "SCORE";
			case SECONDS -> "TIME";
			case CHIPS -> "CHIPS";
			case WINS -> c.board().equals("wins_blackjack") ? "HANDS" : "WINS";
		};
	}

	private static String localLine(Choice c, Leaderboards lb) {
		return switch (c.kind()) {
			case BEST -> "Your best on this computer: " + localBest(c, lb);
			case SECONDS -> "Your time on this computer: " + LeaderboardPanel.time(JamesTime.localSeconds());
			case WINS, CHIPS -> null;
		};
	}

	private static String emptyMain(Choice c) {
		return switch (c.kind()) {
			case BEST -> "No scores yet";
			case SECONDS -> "No time yet";
			case WINS -> "No wins yet";
			case CHIPS -> "Nobody has chips yet";
		};
	}

	private static String emptySub(Choice c) {
		return switch (c.kind()) {
			case BEST -> "Finish a run to take #1";
			case SECONDS -> "Turn on James Mode in Settings to start the clock";
			case CHIPS -> "Play Blackjack to get on the board";
			case WINS -> c.board().equals("wins_blackjack") ? "Beat the house in a table with friends to take #1"
					: "Beat a friend through the relay to take #1";
		};
	}
}
