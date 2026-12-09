package dev.minigames.ui;

import dev.minigames.MinigamesClient;
import dev.minigames.game.Connect4Session;
import dev.minigames.mc.Gfx;

/** The Connect 4 board. */
public final class Connect4Screen extends GameScreenBase {
	private static final int COLS = Connect4Session.COLS, ROWS = Connect4Session.ROWS;
	// a navy board with darker holes, and the classic red and yellow discs
	private static final int BOARD_FILL = 0xFF1D2850;
	private static final int BOARD_EDGE = 0xFF34457E;
	private static final int HOLE = 0xFF0D1124;
	private static final int RED_DISC = 0xFFFF5D6C, YELLOW_DISC = 0xFFFFCF5C;

	private final Connect4Session game;
	private float turnBar = -1;
	private int px, py, pw, ph, cell, pad, boardX, boardY, boardW, boardH, ghostY, ghostH;

	public Connect4Screen(Connect4Session session) {
		super(session);
		this.game = session;
	}

	@Override
	protected void init() {
		pw = Math.min(360, width - 24);
		ph = Math.min(360, height - 24);
		px = (width - pw) / 2;
		py = (height - ph) / 2;
		pad = 6;
		int top = py + 74;
		int availH = ph - 74 - 58;
		// six rows plus a slightly smaller row above the board for the ghost disc
		cell = Math.max(14, Math.min((pw - 40 - pad * 2) / COLS, Math.round((availH - pad * 2) / 6.8f)));
		ghostH = Math.round(cell * 0.8f);
		boardW = cell * COLS + pad * 2;
		boardH = cell * ROWS + pad * 2;
		boardX = px + (pw - boardW) / 2;
		ghostY = top;
		boardY = top + ghostH;
	}

	private static int discColor(int disc) {
		return disc == Connect4Session.FIRST ? RED_DISC : YELLOW_DISC;
	}

	private float colX(int col) {
		return boardX + pad + col * cell + cell / 2f;
	}

	private float rowY(int row) {
		return boardY + pad + (ROWS - 1 - row) * cell + cell / 2f;
	}

	@Override
	protected void drawContents(Gfx g) {
		long now = MinigamesClient.now();
		panel(px, py, pw, ph);
		Theme.panel(g, px, py, pw, ph, 14);
		header(g, "Connect 4", px, py, pw);
		drawPlayers(g);
		drawBoard(g, now);
		drawFooter(g, now);
	}

	private void drawPlayers(Gfx g) {
		int y = py + 40;
		int chipW = (pw - 32 - 40) / 2;
		int leftX = px + 16, rightX = px + pw - 16 - chipW;
		chip(g, leftX, y, chipW, you());
		chip(g, rightX, y, chipW, game.opponent());
		drawDisc(g, leftX + 12, y + 11, 5, discColor(game.myDisc()));
		drawDisc(g, rightX + 12, y + 11, 5, discColor(game.theirDisc()));

		String score = game.myWins() + "  -  " + game.theirWins();
		Theme.textCentered(g, font, score, px + pw / 2, y + 7, Theme.TEXT_DIM);

		boolean over = game.isOver() || session.isEnded();
		float target = game.turnDisc() == game.myDisc() ? 0f : 1f;
		int color = discColor(game.turnDisc());
		if (!over) turnBar = slideBar(g, turnBar, target, leftX, rightX, y + 24, chipW, color);
	}

	/** A disc with a slightly darker rim. */
	private void drawDisc(Gfx g, float cx, float cy, int r, int color) {
		int x = Math.round(cx), y = Math.round(cy);
		Theme.dot(g, x, y, r, Theme.lerp(color, 0xFF000000, 0.25f));
		if (r > 3) {
			Theme.dot(g, x, y, r - Math.max(1, r / 6), color);
			// a soft shine up and to the left
			if (r >= 5) Theme.dot(g, x - r / 3, y - r / 3, Math.max(1, r / 4), Theme.lerp(color, 0xFFFFFFFF, 0.35f));
		}
	}

	private void drawBoard(Gfx g, long now) {
		boolean myTurn = game.isMyTurn();
		float winP = game.isOver() ? Theme.easeOut((now - game.overAt()) / 400f) : 0f;
		float roundIn = Theme.easeOut((now - game.roundStartedAt()) / 300f);
		int discR = Math.max(4, Math.round(cell * 0.38f));
		int holeR = discR;

		// board slides up a touch at the start of each round
		int lift = Math.round((1 - roundIn) * 6);
		Theme.beginBatch();
		Theme.card(g, boardX, boardY + lift, boardW, boardH, 10, BOARD_FILL, BOARD_EDGE);
		// a subtle bevel: light along the top, dark along the bottom
		Theme.roundRect(g, boardX + 8, boardY + lift + 1, boardW - 16, 1, 0, Theme.lerp(BOARD_FILL, 0xFFFFFFFF, 0.12f));
		Theme.roundRect(g, boardX + 8, boardY + lift + boardH - 3, boardW - 16, 2, 0, Theme.lerp(BOARD_FILL, 0xFF000000, 0.3f));

		int totalH = ghostH + boardH;
		for (int col = 0; col < COLS; col++) {
			int cx0 = boardX + pad + col * cell;
			boolean canPlay = myTurn && game.landingRow(col) >= 0;
			boolean hovered = canPlay && isHovered(cx0, ghostY, cell, totalH);
			float hv = hoverAnim("col" + col, hovered);
			if (hv > 0.01f) {
				Theme.roundRect(g, cx0 + 1, boardY + pad - 3 + lift, cell - 2, ROWS * cell + 6, (cell - 2) / 2,
						Theme.alpha(Theme.lerp(BOARD_FILL, 0xFFFFFFFF, 0.1f), hv));
				Theme.dot(g, Math.round(colX(col)), Math.round(ghostY + ghostH / 2f), discR,
						Theme.alpha(discColor(game.myDisc()), 0.5f * hv));
			}
			for (int row = 0; row < ROWS; row++) {
				Theme.dot(g, Math.round(colX(col)), Math.round(rowY(row)) + lift, holeR, HOLE);
			}
			if (canPlay) {
				final int c = col;
				clickable(cx0, ghostY, cell, totalH, () -> game.play(c));
			}
		}
		Theme.endBatch(g);

		float pulse = 0.5f + 0.5f * (float) Math.sin(now / 160.0);
		for (int col = 0; col < COLS; col++) {
			for (int row = 0; row < ROWS; row++) {
				int disc = game.cell(col, row);
				if (disc == Connect4Session.EMPTY) continue;
				float cx = colX(col), cy = rowY(row) + lift;
				cy = fallY(cy, row, now - game.placedAt(col, row));
				int color = discColor(disc);
				int r = discR;
				boolean win = game.isWinCell(col, row);
				if (game.isDraw()) {
					color = Theme.lerp(color, HOLE, 0.35f * winP);
				} else if (game.isOver() && !win) {
					color = Theme.lerp(color, HOLE, 0.55f * winP);
				}
				if (win && winP > 0) {
					Theme.ring(g, cx, cy, discR + 2.5f, 1, 1.5f, Theme.alpha(0xFFFFFFFF, (0.35f + 0.5f * pulse) * winP));
					r = discR + Math.round(pulse * winP);
				}
				drawDisc(g, cx, cy, r, color);
				if (col == game.lastCol() && row == game.lastRow() && !game.isOver()) {
					Theme.dot(g, Math.round(cx), Math.round(cy), Math.max(1, discR / 4), Theme.alpha(0xFFFFFFFF, 0.55f));
				}
			}
		}
	}

	/** Where a disc dropped `age` ms ago is drawn: falls with gravity, then a small bounce. */
	private float fallY(float endY, int row, long age) {
		float startY = ghostY + ghostH / 2f;
		int rowsFallen = ROWS - row;
		float dur = 160 + 45 * rowsFallen;
		float p = age / dur;
		if (p >= 1) return endY;
		if (p < 0.75f) {
			float t = p / 0.75f;
			return startY + (endY - startY) * t * t;
		}
		float q = (p - 0.75f) / 0.25f;
		return endY - (float) Math.sin(q * Math.PI) * cell * 0.12f;
	}

	private void drawFooter(Gfx g, long now) {
		int y = boardY + boardH + 10;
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
			color = discColor(game.myDisc());
		} else if (spectating()) {
			status = (game.turnDisc() == game.myDisc() ? you() : game.opponent()) + "'s turn";
			color = discColor(game.turnDisc());
		} else {
			status = "Waiting for " + game.opponent() + ".".repeat((int) ((now / 400) % 4));
			color = Theme.TEXT_DIM;
		}
		statusText(g, status, color, game.isOver() && !session.isEnded(), game.overAt(), cx, y, pw - 24);

		int by = py + ph - 32;
		if (session.isEnded()) {
			backToMenuButton(g, cx, by);
		} else if (game.isOver()) {
			rematchButton(g, cx, by, pw - 40, game.iWantRematch(), game.theyWantRematch(), game::requestRematch);
		}
	}
}
