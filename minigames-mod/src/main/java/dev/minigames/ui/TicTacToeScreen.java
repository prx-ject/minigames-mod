package dev.minigames.ui;

import dev.minigames.MinigamesClient;
import dev.minigames.game.TicTacToeSession;
import net.minecraft.client.gui.GuiGraphicsExtractor;

/** The tic tac toe board. */
public final class TicTacToeScreen extends GameScreenBase {
	private static final int GAP = 6;

	private final TicTacToeSession game;
	private float turnBar = -1;
	private int px, py, pw, ph, cell, boardX, boardY;

	public TicTacToeScreen(TicTacToeSession session) {
		super(session);
		this.game = session;
	}

	@Override
	protected void init() {
		pw = Math.min(270, width - 24);
		ph = Math.min(330, height - 24);
		px = (width - pw) / 2;
		py = (height - ph) / 2;
		int boardSpace = Math.min(pw - 40, ph - 160);
		cell = Math.max(24, (boardSpace - GAP * 2) / 3);
		int boardSize = cell * 3 + GAP * 2;
		boardX = px + (pw - boardSize) / 2;
		boardY = py + 84;
	}

	private int markColor(int mark) {
		return mark == TicTacToeSession.X ? Theme.X_COLOR : Theme.O_COLOR;
	}

	@Override
	protected void drawContents(GuiGraphicsExtractor g) {
		long now = MinigamesClient.now();
		panel(px, py, pw, ph);
		Theme.shadow(g, px, py, pw, ph, 14, 1f);
		Theme.card(g, px, py, pw, ph, 14, Theme.PANEL, Theme.PANEL_EDGE);

		// header
		Theme.textScaled(g, font, "Tic Tac Toe", px + 16, py + 14, 1.35f, Theme.TEXT);
		button(g, "leave", session.isEnded() ? "Close" : "Leave", px + pw - 16 - 50, py + 12, 50, 16, UiScreen.Style.DANGER, true, this::leave);

		drawPlayers(g);
		drawBoard(g, now);
		drawFooter(g, now);
	}

	private void drawPlayers(GuiGraphicsExtractor g) {
		int y = py + 40;
		int chipW = (pw - 32 - 40) / 2;
		int leftX = px + 16, rightX = px + pw - 16 - chipW;

		drawChip(g, leftX, y, chipW, you(), game.myMark());
		drawChip(g, rightX, y, chipW, game.opponent(), game.theirMark());

		String score = game.myWins() + "  -  " + game.theirWins();
		Theme.textCentered(g, font, score, px + pw / 2, y + 7, Theme.TEXT_DIM);

		// sliding bar under whose turn it is
		boolean over = game.isOver() || session.isEnded();
		float target = game.turnMark() == game.myMark() ? 0f : 1f;
		if (turnBar < 0) turnBar = target;
		turnBar = Theme.approach(turnBar, target, dt, 14f);
		int barX = Math.round(leftX + (rightX - leftX) * turnBar);
		int barColor = Theme.lerp(markColor(game.myMark()), markColor(game.theirMark()), turnBar);
		if (!over) Theme.roundRect(g, barX + 10, y + 24, chipW - 20, 2, 1, barColor);
	}

	private void drawChip(GuiGraphicsExtractor g, int x, int y, int w, String name, int mark) {
		Theme.card(g, x, y, w, 22, 11, Theme.SURFACE, Theme.SURFACE_EDGE);
		int color = markColor(mark);
		int cx = x + 12, cy = y + 11;
		if (mark == TicTacToeSession.X) {
			Theme.line(g, cx - 3.5f, cy - 3.5f, cx + 3.5f, cy + 3.5f, 1, 2f, color);
			Theme.line(g, cx + 3.5f, cy - 3.5f, cx - 3.5f, cy + 3.5f, 1, 2f, color);
		} else {
			Theme.ring(g, cx, cy, 4f, 1, 2f, color);
		}
		Theme.text(g, font, Theme.fit(font, name, w - 28), x + 22, y + 7, Theme.TEXT);
	}

	private void drawBoard(GuiGraphicsExtractor g, long now) {
		boolean myTurn = game.isMyTurn();
		int[] win = game.winLine();
		float winP = game.isOver() ? Theme.easeOut((now - game.overAt()) / 400f) : 0f;
		float roundIn = Theme.easeOutBack((now - game.roundStartedAt()) / 350f);

		for (int i = 0; i < 9; i++) {
			int col = i % 3, row = i / 3;
			int x = boardX + col * (cell + GAP), y = boardY + row * (cell + GAP);
			int mark = game.cell(i);
			boolean canPlay = myTurn && mark == TicTacToeSession.EMPTY;
			boolean hovered = canPlay && isHovered(x, y, cell, cell);
			float hv = hoverAnim("cell" + i, hovered);

			// cells pop in at the start of each round, one after another
			float pop = Theme.clamp(roundIn * 1.4f - i * 0.05f);
			int inset = Math.round((1 - pop) * cell * 0.15f);

			int fill = Theme.lerp(Theme.SURFACE, Theme.SURFACE_HOVER, hv);
			int edge = Theme.lerp(Theme.SURFACE_EDGE, markColor(game.myMark()), hv * 0.7f);
			if (i == game.lastPlaced() && !game.isOver()) edge = Theme.lerp(edge, markColor(mark), 0.45f);
			boolean inWin = win != null && (win[0] == i || win[1] == i || win[2] == i);
			if (inWin) {
				fill = Theme.lerp(fill, Theme.lerp(Theme.SURFACE, markColor(mark), 0.18f), winP);
				edge = Theme.lerp(edge, markColor(mark), winP);
			}
			Theme.card(g, x + inset, y + inset, cell - inset * 2, cell - inset * 2, 10, fill, edge);

			float cx = x + cell / 2f, cy = y + cell / 2f;
			if (mark != TicTacToeSession.EMPTY) {
				float p = Theme.clamp((now - game.placedAt(i)) / 280f);
				int color = markColor(mark);
				if (game.isDraw()) color = Theme.lerp(color, Theme.SURFACE, 0.35f * winP);
				else if (game.isOver() && !inWin) color = Theme.lerp(color, Theme.SURFACE, 0.6f * winP);
				drawMark(g, mark, cx, cy, p, color);
			} else if (hv > 0.02f) {
				int ghost = Theme.lerp(fill, markColor(game.myMark()), 0.3f * hv);
				drawMark(g, game.myMark(), cx, cy, 1f, ghost);
			}
			if (canPlay) {
				final int idx = i;
				clickable(x, y, cell, cell, () -> game.play(idx));
			}
		}

		if (win != null && winP > 0) {
			float ax = centerX(win[0]), ay = centerY(win[0]);
			float bx = centerX(win[2]), by = centerY(win[2]);
			float ext = cell * 0.35f;
			float len = (float) Math.hypot(bx - ax, by - ay);
			float ux = (bx - ax) / len, uy = (by - ay) / len;
			Theme.line(g, ax - ux * ext, ay - uy * ext, bx + ux * ext, by + uy * ext, winP, 4f,
					markColor(game.cell(win[0])));
		}
	}

	private float centerX(int i) {
		return boardX + (i % 3) * (cell + GAP) + cell / 2f;
	}

	private float centerY(int i) {
		return boardY + (i / 3) * (cell + GAP) + cell / 2f;
	}

	private void drawMark(GuiGraphicsExtractor g, int mark, float cx, float cy, float p, int color) {
		float r = cell * 0.26f;
		float th = Math.max(3f, cell / 11f);
		if (mark == TicTacToeSession.X) {
			float a = Theme.easeOut(p * 2), b = Theme.easeOut(p * 2 - 1);
			Theme.line(g, cx - r, cy - r, cx + r, cy + r, a, th, color);
			Theme.line(g, cx + r, cy - r, cx - r, cy + r, b, th, color);
		} else {
			Theme.ring(g, cx, cy, r, Theme.easeOut(p), th, color);
		}
	}

	private void drawFooter(GuiGraphicsExtractor g, long now) {
		int boardBottom = boardY + cell * 3 + GAP * 2;
		int y = boardBottom + 12;
		int cx = px + pw / 2;

		String status;
		int color;
		if (session.isEnded()) {
			status = session.endReason();
			color = Theme.RED;
		} else if (game.iWon()) {
			status = spectating() ? you() + " wins" : "You win!";
			color = Theme.GREEN;
		} else if (game.theyWon()) {
			status = game.opponent() + " wins";
			color = Theme.RED;
		} else if (game.isDraw()) {
			status = "It's a draw";
			color = Theme.AMBER;
		} else if (game.isMyTurn()) {
			status = "Your turn";
			color = markColor(game.myMark());
		} else if (spectating()) {
			boolean first = game.turnMark() == game.myMark();
			status = (first ? you() : game.opponent()) + "'s turn";
			color = markColor(game.turnMark());
		} else {
			float dots = (now / 400) % 4;
			status = "Waiting for " + game.opponent() + ".".repeat((int) dots);
			color = Theme.TEXT_DIM;
		}
		if (game.isOver() && !session.isEnded()) {
			float s = 1f + 0.25f * Theme.easeOutBack((now - game.overAt()) / 400f);
			int w = Math.round(font.width(status) * s);
			Theme.textScaled(g, font, status, cx - w / 2f, y, s, color);
		} else {
			Theme.textCentered(g, font, Theme.fit(font, status, pw - 24), cx, y, color);
		}

		int by = py + ph - 32;
		if (session.isEnded()) {
			button(g, "menu", "Back to menu", cx - 50, by, 100, 20, UiScreen.Style.SECONDARY, true, () -> {
				MinigamesClient.state().forget(session);
				minecraft.gui.setScreen(new MenuScreen());
			});
		} else if (game.isOver() && spectating()) {
			String w = game.iWantRematch() || game.theyWantRematch() ? "Rematch asked for" : "Waiting for a rematch";
			Theme.textCentered(g, font, w, cx, by + 6, Theme.TEXT_FAINT);
		} else if (game.isOver()) {
			String label;
			UiScreen.Style style;
			boolean enabled = !game.iWantRematch();
			if (game.iWantRematch()) {
				label = "Waiting for " + game.opponent();
				style = UiScreen.Style.SECONDARY;
			} else if (game.theyWantRematch()) {
				label = "Accept rematch";
				style = UiScreen.Style.SUCCESS;
			} else {
				label = "Rematch";
				style = UiScreen.Style.PRIMARY;
			}
			int w = Math.max(100, font.width(label) + 24);
			button(g, "rematch", Theme.fit(font, label, pw - 40), cx - w / 2, by, w, 20, style, enabled, game::requestRematch);
			if (game.theyWantRematch() && !game.iWantRematch()) {
				Theme.textCentered(g, font, game.opponent() + " wants a rematch", cx, by - 12, Theme.TEXT_DIM);
			}
		}
	}

	private void leave() {
		if (session.isEnded()) MinigamesClient.state().forget(session);
		else MinigamesClient.state().leave(session);
		minecraft.gui.setScreen(new MenuScreen());
	}

	@Override
	public void onClose() {
		// Closing with Esc keeps the match running; it stays in the menu under "Your matches".
		if (session.isEnded()) MinigamesClient.state().forget(session);
		super.onClose();
	}
}
