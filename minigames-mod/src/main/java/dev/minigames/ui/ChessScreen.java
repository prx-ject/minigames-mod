package dev.minigames.ui;

import java.util.List;

import dev.minigames.MinigamesClient;
import dev.minigames.game.ChessPosition;
import dev.minigames.game.ChessSession;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.MouseButtonEvent;

/** The chess board, with a side panel for players, moves and actions. */
public final class ChessScreen extends GameScreenBase {
	private static final int LIGHT = 0xFF4A5468, DARK = 0xFF323A4B;
	private static final int[] PROMOS = {ChessPosition.QUEEN, ChessPosition.ROOK, ChessPosition.BISHOP, ChessPosition.KNIGHT};
	private static final int MOVE_ANIM_MS = 200;

	private final ChessSession game;
	private int px, py, pw, ph, cell, boardX, boardY, board;

	private int selected = -1;
	private boolean pressed, dragging;
	private int pressX, pressY;
	/** A pawn move waiting for the promotion piece, or -1. */
	private int promoFrom = -1, promoTo = -1;
	/** movedAt of a move made by dragging, which shouldn't slide in from its old square. */
	private long noAnimFor = -1;
	private long resignArmedAt;

	public ChessScreen(ChessSession session) {
		super(session);
		this.game = session;
	}

	@Override
	protected void init() {
		pw = Math.min(460, width - 24);
		ph = Math.min(340, height - 24);
		px = (width - pw) / 2;
		py = (height - ph) / 2;
		boardY = py + 40;
		int size = Math.min(ph - 40 - 16, pw - 32 - 150);
		cell = Math.max(10, size / 8);
		board = cell * 8;
		boardX = px + 18;
	}

	// ----- coordinates (board flipped so your color is at the bottom) -----

	private int squareAt(int col, int row) {
		return game.iAmWhite() ? (7 - row) * 8 + col : row * 8 + (7 - col);
	}

	private int colOf(int sq) {
		return game.iAmWhite() ? ChessPosition.file(sq) : 7 - ChessPosition.file(sq);
	}

	private int rowOf(int sq) {
		return game.iAmWhite() ? 7 - ChessPosition.rank(sq) : ChessPosition.rank(sq);
	}

	private int sqX(int sq) {
		return boardX + colOf(sq) * cell;
	}

	private int sqY(int sq) {
		return boardY + rowOf(sq) * cell;
	}

	private int squareUnderMouse() {
		if (mouseX < boardX || mouseY < boardY || mouseX >= boardX + board || mouseY >= boardY + board) return -1;
		return squareAt((mouseX - boardX) / cell, (mouseY - boardY) / cell);
	}

	// ----- drawing -----

	@Override
	protected void drawContents(GuiGraphicsExtractor g) {
		long now = MinigamesClient.now();
		panel(px, py, pw, ph);
		Theme.shadow(g, px, py, pw, ph, 14, 1f);
		Theme.card(g, px, py, pw, ph, 14, Theme.PANEL, Theme.PANEL_EDGE);
		header(g, "Chess", px, py, pw);
		if (game.isOver() || !game.isMyTurn()) {
			selected = -1;
			promoFrom = promoTo = -1;
		}
		if (pressed && !dragging && Math.hypot(mouseX - pressX, mouseY - pressY) > 3) dragging = true;
		drawBoard(g, now);
		drawSide(g, now);
	}

	private void drawBoard(GuiGraphicsExtractor g, long now) {
		ChessPosition pos = game.position();
		Theme.card(g, boardX - 4, boardY - 4, board + 8, board + 8, 8, Theme.SURFACE, Theme.SURFACE_EDGE);
		int hover = squareUnderMouse();
		List<ChessPosition.Move> targets = selected >= 0 ? pos.legalMovesFrom(selected) : List.of();
		boolean myTurn = game.isMyTurn() && promoFrom < 0;

		for (int row = 0; row < 8; row++) {
			for (int col = 0; col < 8; col++) {
				int sq = squareAt(col, row);
				int x = boardX + col * cell, y = boardY + row * cell;
				boolean light = ((ChessPosition.file(sq) + ChessPosition.rank(sq)) & 1) == 1;
				int color = light ? LIGHT : DARK;
				if (sq == game.lastFrom() || sq == game.lastTo()) color = Theme.lerp(color, Theme.ACCENT, 0.28f);
				if (sq == selected) color = Theme.lerp(color, Theme.ACCENT, 0.5f);
				boolean canHover = myTurn && (isMine(pos.piece(sq)) || isTarget(targets, sq));
				float hv = hoverAnim("sq" + sq, canHover && sq == hover);
				color = Theme.lerp(color, 0xFFFFFFFF, 0.08f * hv);
				g.fill(x, y, x + cell, y + cell, color);

				// coordinates: ranks down the left edge, files along the bottom
				int labelColor = light ? DARK : LIGHT;
				if (col == 0) Theme.textScaled(g, font, String.valueOf(ChessPosition.rank(sq) + 1), x + 1.5f, y + 1.5f, 0.6f, labelColor);
				if (row == 7) {
					String f = String.valueOf((char) ('a' + ChessPosition.file(sq)));
					Theme.textScaled(g, font, f, x + cell - font.width(f) * 0.6f - 1.5f, y + cell - 6.5f, 0.6f, labelColor);
				}
			}
		}

		// red glow under a king in check
		int toMove = pos.sideToMove();
		if (pos.inCheck(toMove)) {
			int k = pos.kingSquare(toMove);
			float pulse = 0.6f + 0.4f * (float) Math.sin(now / 200.0);
			int kx = sqX(k) + cell / 2, ky = sqY(k) + cell / 2;
			Theme.dot(g, kx, ky, Math.round(cell * 0.48f), Theme.alpha(Theme.RED, 0.35f * pulse));
			Theme.dot(g, kx, ky, Math.round(cell * 0.32f), Theme.alpha(Theme.RED, 0.35f * pulse));
		}

		// pieces
		float anim = game.movedAt() == noAnimFor ? 1f : Theme.easeOut((now - game.movedAt()) / (float) MOVE_ANIM_MS);
		for (int sq = 0; sq < 64; sq++) {
			int p = pos.piece(sq);
			if (p == ChessPosition.EMPTY) continue;
			if (dragging && sq == selected) {
				ChessPieces.draw(g, Math.abs(p), p > 0 ? ChessPieces.WHITE_FILL : ChessPieces.BLACK_FILL,
						p > 0 ? ChessPieces.WHITE_EDGE : ChessPieces.BLACK_EDGE, sqX(sq), sqY(sq), cell, 0.3f);
				continue;
			}
			float x = sqX(sq), y = sqY(sq);
			if (sq == game.lastTo() && anim < 1 && game.lastFrom() >= 0) {
				x = sqX(game.lastFrom()) + (x - sqX(game.lastFrom())) * anim;
				y = sqY(game.lastFrom()) + (y - sqY(game.lastFrom())) * anim;
			}
			ChessPieces.draw(g, p, x, y, cell);
		}

		// legal targets: dots for quiet moves, rings for captures
		for (ChessPosition.Move m : targets) {
			if (m.promo() != 0 && m.promo() != ChessPosition.QUEEN) continue;
			float cx = sqX(m.to()) + cell / 2f, cy = sqY(m.to()) + cell / 2f;
			boolean capture = pos.capturedBy(m) != ChessPosition.EMPTY;
			if (capture) Theme.ring(g, cx, cy, cell * 0.42f, 1, Math.max(1.5f, cell / 14f), 0x660A0C10);
			else Theme.dot(g, Math.round(cx), Math.round(cy), Math.max(2, Math.round(cell * 0.14f)), 0x660A0C10);
		}

		// the dragged piece follows the mouse
		if (dragging && selected >= 0 && pos.piece(selected) != ChessPosition.EMPTY) {
			float s = cell * 1.1f;
			ChessPieces.draw(g, pos.piece(selected), mouseX - s / 2, mouseY - s / 2, s);
		}

		if (myTurn || selected >= 0) clickable(boardX, boardY, board, board, this::onBoardPress);
		if (promoFrom >= 0) drawPromoPicker(g);
		if (game.isOver()) drawResultBanner(g, now);
	}

	private boolean isMine(int piece) {
		return piece != ChessPosition.EMPTY && Integer.signum(piece) == game.myColor();
	}

	private static boolean isTarget(List<ChessPosition.Move> targets, int sq) {
		for (ChessPosition.Move m : targets) {
			if (m.to() == sq) return true;
		}
		return false;
	}

	private void drawPromoPicker(GuiGraphicsExtractor g) {
		int n = PROMOS.length;
		int tile = Math.max(16, cell);
		int w = n * tile + (n + 1) * 4, h = tile + 8;
		int x = Math.max(boardX, Math.min(boardX + board - w, sqX(promoTo) + cell / 2 - w / 2));
		int y = boardY + board / 2 - h / 2;
		g.fill(boardX, boardY, boardX + board, boardY + board, 0x88000000);
		clickable(boardX, boardY, board, board, () -> promoFrom = promoTo = -1); // click outside cancels
		Theme.shadow(g, x, y, w, h, 8, 1f);
		Theme.card(g, x, y, w, h, 8, Theme.PANEL, Theme.ACCENT);
		for (int i = 0; i < n; i++) {
			int tx = x + 4 + i * (tile + 4), ty = y + 4;
			float hv = hoverAnim("promo" + i, isHovered(tx, ty, tile, tile));
			Theme.roundRect(g, tx, ty, tile, tile, 6, Theme.lerp(Theme.SURFACE, Theme.SURFACE_HOVER, hv));
			ChessPieces.draw(g, PROMOS[i] * game.myColor(), tx, ty - hv, tile);
			final int promo = PROMOS[i];
			clickable(tx, ty, tile, tile, () -> {
				int from = promoFrom, to = promoTo;
				promoFrom = promoTo = -1;
				selected = -1;
				game.play(from, to, promo);
			});
		}
	}

	private void drawResultBanner(GuiGraphicsExtractor g, long now) {
		float a = Theme.easeOut((now - game.overAt() - 250) / 300f);
		if (a <= 0) return;
		String text = game.resultText();
		int color = switch (game.outcome()) {
			case WIN -> Theme.GREEN;
			case LOSS -> Theme.RED;
			default -> Theme.AMBER;
		};
		float s = 1.25f;
		int w = Math.min(board - 16, Math.round(font.width(text) * s) + 28), h = 26;
		int x = boardX + (board - w) / 2, y = boardY + board / 2 - h / 2 + Math.round((1 - a) * 6);
		g.fill(boardX, boardY, boardX + board, boardY + board, Theme.alpha(0x66000000, a));
		Theme.card(g, x, y, w, h, 10, Theme.alpha(Theme.PANEL, a), Theme.alpha(color, a));
		String fitted = Theme.fit(font, text, Math.round((w - 16) / s));
		Theme.textScaled(g, font, fitted, x + w / 2f - font.width(fitted) * s / 2f, y + 8, s, Theme.alpha(color, a));
	}

	// ----- side panel -----

	private void drawSide(GuiGraphicsExtractor g, long now) {
		int sx = boardX + board + 14, sw = px + pw - 16 - sx;
		int top = boardY - 4, bottom = boardY + board + 4;

		// opponent at the top, you at the bottom, like the board
		int theirColor = -game.myColor();
		drawPlayer(g, sx, top, sw, game.opponent(), theirColor, game.theyCaptured(), !game.isOver() && game.position().sideToMove() == theirColor);
		drawPlayer(g, sx, bottom - 36, sw, you(), game.myColor(), game.iCaptured(), game.isMyTurn() || (spectating() && !game.isOver() && game.position().sideToMove() == game.myColor()));

		// move list
		int listY = top + 40, listH = bottom - 36 - 70 - listY;
		if (listH > 20) drawMoveList(g, sx, listY, sw, listH);

		// status and buttons
		int by = bottom - 36 - 26;
		int cx = sx + sw / 2;
		String dots = ".".repeat((int) ((now / 400) % 4));
		if (session.isEnded()) {
			Theme.textCentered(g, font, Theme.fit(font, session.endReason(), sw), cx, by - 14, Theme.RED);
			button(g, "menu", "Back to menu", sx, by, sw, 20, UiScreen.Style.SECONDARY, true, () -> {
				MinigamesClient.state().forget(session);
				minecraft.gui.setScreen(new MenuScreen());
			});
			return;
		}
		if (spectating()) {
			String st;
			if (game.isOver()) st = game.resultText();
			else if (game.theyOfferedDraw() || game.iOfferedDraw()) st = "Draw offered";
			else {
				boolean firstMoves = game.position().sideToMove() == game.myColor();
				st = (firstMoves ? you() : game.opponent()) + " to move" + (game.position().inCheck(game.position().sideToMove()) ? " (check)" : "");
			}
			Theme.textCentered(g, font, Theme.fit(font, st, sw), cx, by + 6, Theme.TEXT_DIM);
			return;
		}
		if (game.isOver()) {
			Theme.textCentered(g, font, Theme.fit(font, game.resultText(), sw), cx, by - 14, Theme.TEXT_DIM);
			String label = game.iWantRematch() ? "Waiting" + dots : game.theyWantRematch() ? "Accept rematch" : "Rematch";
			UiScreen.Style style = game.iWantRematch() ? UiScreen.Style.SECONDARY
					: game.theyWantRematch() ? UiScreen.Style.SUCCESS : UiScreen.Style.PRIMARY;
			button(g, "rematch", Theme.fit(font, label, sw - 8), sx, by, sw, 20, style, !game.iWantRematch(), game::requestRematch);
			return;
		}
		if (game.theyOfferedDraw()) {
			Theme.textCentered(g, font, Theme.fit(font, game.opponent() + " offers a draw", sw), cx, by - 14, Theme.AMBER);
			int bw = (sw - 4) / 2;
			button(g, "accept", "Accept", sx, by, bw, 20, UiScreen.Style.SUCCESS, true, game::acceptDraw);
			button(g, "decline", "Decline", sx + bw + 4, by, bw, 20, UiScreen.Style.SECONDARY, true, game::declineDraw);
			return;
		}

		String status;
		int color;
		ChessPosition pos = game.position();
		if (game.isMyTurn()) {
			status = pos.inCheck(game.myColor()) ? "Check! Your move" : "Your move";
			color = pos.inCheck(game.myColor()) ? Theme.RED : Theme.TEXT;
		} else {
			status = "Waiting for " + game.opponent() + dots;
			color = Theme.TEXT_DIM;
		}
		if (now - game.drawDeclinedAt() < 3000 && game.drawDeclinedAt() > 0) {
			status = "Draw declined";
			color = Theme.AMBER;
		}
		Theme.textCentered(g, font, Theme.fit(font, status, sw), cx, by - 14, color);

		int bw = (sw - 4) / 2;
		boolean armed = now - resignArmedAt < 3000;
		button(g, "resign", armed ? "Sure?" : "Resign", sx, by, bw, 20, UiScreen.Style.DANGER, true, () -> {
			if (MinigamesClient.now() - resignArmedAt < 3000) {
				resignArmedAt = 0;
				game.resign();
			} else {
				resignArmedAt = MinigamesClient.now();
			}
		});
		button(g, "draw", game.iOfferedDraw() ? "Offered" : "Offer draw", sx + bw + 4, by, bw, 20, UiScreen.Style.SECONDARY,
				!game.iOfferedDraw(), game::offerDraw);
	}

	private void drawPlayer(GuiGraphicsExtractor g, int x, int y, int w, String name, int color, List<Integer> captured, boolean active) {
		float hv = hoverAnim("turn:" + name, active);
		Theme.card(g, x, y, w, 22, 11, Theme.SURFACE, Theme.lerp(Theme.SURFACE_EDGE, Theme.ACCENT, hv));
		ChessPieces.draw(g, ChessPosition.KING * color, x + 4, y + 3, 16);
		Theme.text(g, font, Theme.fit(font, name, w - 28), x + 23, y + 7, Theme.TEXT);
		// captured pieces, overlapping a little when there are many
		int n = captured.size();
		if (n == 0) return;
		float step = Math.min(9f, (w - 12) / (float) Math.max(1, n));
		for (int i = 0; i < n; i++) {
			ChessPieces.draw(g, captured.get(i), x + 2 + i * step, y + 24, 11);
		}
	}

	private void drawMoveList(GuiGraphicsExtractor g, int x, int y, int w, int h) {
		Theme.card(g, x, y, w, h, 8, Theme.SURFACE, Theme.SURFACE_EDGE);
		List<String> moves = game.sanMoves();
		int lines = (moves.size() + 1) / 2;
		int lineH = 10;
		int visible = Math.max(1, (h - 8) / lineH);
		int first = Math.max(0, lines - visible);
		if (lines == 0) {
			Theme.textCentered(g, font, "No moves yet", x + w / 2, y + h / 2 - 4, Theme.TEXT_FAINT);
			return;
		}
		g.enableScissor(x + 1, y + 1, x + w - 1, y + h - 1);
		int colW = (w - 30) / 2;
		for (int line = first; line < lines; line++) {
			int ly = y + 5 + (line - first) * lineH;
			Theme.text(g, font, (line + 1) + ".", x + 6, ly, Theme.TEXT_FAINT);
			int wi = line * 2, bi = wi + 1;
			boolean lastW = wi == moves.size() - 1, lastB = bi == moves.size() - 1;
			Theme.text(g, font, Theme.fit(font, moves.get(wi), colW), x + 26, ly, lastW ? Theme.TEXT : Theme.TEXT_DIM);
			if (bi < moves.size()) Theme.text(g, font, Theme.fit(font, moves.get(bi), colW), x + 26 + colW, ly, lastB ? Theme.TEXT : Theme.TEXT_DIM);
		}
		g.disableScissor();
	}

	// ----- input -----

	private void onBoardPress() {
		int sq = squareUnderMouse();
		if (sq < 0 || !game.isMyTurn()) return;
		ChessPosition pos = game.position();
		if (selected >= 0 && selected != sq && isTarget(pos.legalMovesFrom(selected), sq)) {
			tryMove(selected, sq, false);
			return;
		}
		if (isMine(pos.piece(sq)) && !pos.legalMovesFrom(sq).isEmpty()) {
			selected = sq;
			pressed = true;
			dragging = false;
			pressX = mouseX;
			pressY = mouseY;
		} else {
			selected = -1;
		}
	}

	private void tryMove(int from, int to, boolean dragged) {
		boolean promotion = false;
		for (ChessPosition.Move m : game.position().legalMovesFrom(from)) {
			if (m.to() == to && m.promo() != 0) promotion = true;
		}
		if (promotion) {
			promoFrom = from;
			promoTo = to;
			return;
		}
		if (game.play(from, to, 0)) {
			if (dragged) noAnimFor = game.movedAt();
			selected = -1;
		}
	}

	@Override
	public boolean mouseReleased(MouseButtonEvent event) {
		if (pressed) {
			pressed = false;
			if (dragging) {
				dragging = false;
				int sq = (int) event.x() >= boardX && (int) event.y() >= boardY && event.x() < boardX + board && event.y() < boardY + board
						? squareAt(((int) event.x() - boardX) / cell, ((int) event.y() - boardY) / cell)
						: -1;
				if (sq >= 0 && sq != selected && selected >= 0 && isTarget(game.position().legalMovesFrom(selected), sq)) {
					tryMove(selected, sq, true);
				}
				return true;
			}
		}
		return super.mouseReleased(event);
	}
}
