package dev.minigames.ui;

import java.util.ArrayList;
import java.util.List;

import dev.minigames.MinigamesClient;
import dev.minigames.game.HoldemSession;
import dev.minigames.game.HoldemSession.Phase;
import dev.minigames.game.HoldemSession.Seat;
import dev.minigames.mc.Gfx;

/**
 * The Texas Hold'em table: opponents along the top, the board and pot in the middle, my seat and the
 * action bar at the bottom. Everything comes from the relay's table (see {@link HoldemSession}).
 */
public final class HoldemScreen extends GameScreenBase {
	public static final int ACCENT = 0xFFD9A441;
	private static final int FELT = 0xFF0F3B2C, FELT_EDGE = 0xFF1E6B4F, FELT_TEXT = 0xFFB7D8C8;
	private static final int SEAT = 0xFF13201B, SEAT_EDGE = 0xFF2A4A3D;
	private static final int CW = 22, CH = 31, BW = 26, BH = 37;

	private final HoldemSession game;
	private int raiseTo;
	private int px, py, pw, ph, fx, fy, fw, fh;
	/** Short windows: smaller seat boxes, pot and status beside the board instead of above and below. */
	private boolean compact;
	private int oh, myh;

	public HoldemScreen(HoldemSession session) {
		super(session);
		bind(com.mojang.blaze3d.platform.InputConstants.KEY_F, "F", "fold");
		bind(com.mojang.blaze3d.platform.InputConstants.KEY_C, "C", "call");
		bind(com.mojang.blaze3d.platform.InputConstants.KEY_R, "R", "raise");
		this.game = session;
	}

	@Override
	protected void init() {
		pw = Math.min(480, width - 20);
		ph = Math.min(300, height - 20);
		px = (width - pw) / 2;
		py = (height - ph) / 2;
		fx = px + 12;
		fy = py + 36;
		fw = pw - 24;
		fh = ph - 36 - 40;
		compact = fh < 180;
		oh = compact ? 38 : 50;
		myh = compact ? 36 : 42;
	}

	@Override
	protected void drawContents(Gfx g) {
		long now = MinigamesClient.now();
		panel(px, py, pw, ph);
		Theme.beginBatch();
		Theme.panel(g, px, py, pw, ph, 14);
		Theme.card(g, fx, fy, fw, fh, 14, FELT, FELT_EDGE);
		Theme.endBatch(g);

		Theme.textScaled(g, font, "Texas Hold'em", px + 16, py + 12, 1.35f, Theme.TEXT);
		String sub = game.hand() > 0 ? "Hand " + game.hand() + "  ·  blinds 5/10" : "Blinds 5/10";
		Theme.text(g, font, sub, px + 16 + Math.round(font.width("Texas Hold'em") * 1.35f) + 10, py + 15, Theme.TEXT_FAINT);
		button(g, "leave", session.isEnded() ? "Close" : "Leave", px + pw - 16 - 50, py + 10, 50, 16, UiScreen.Style.DANGER, true, this::leaveMatch);

		List<Seat> seats = game.seats();
		Seat me = game.mySeat();
		List<Seat> others = new ArrayList<>();
		for (Seat s : seats) if (s != me) others.add(s);

		// opponents along the top
		int n = Math.max(1, others.size());
		int sw = Math.min(140, (fw - 16 - (n - 1) * 8) / n);
		int rowW = n * sw + (n - 1) * 8;
		int sx0 = fx + (fw - rowW) / 2, sy = fy + 8;
		Cards.begin();
		for (int i = 0; i < others.size(); i++) drawSeatBox(g, others.get(i), sx0 + i * (sw + 8), sy, sw, oh, now, false);

		// the board and the pot
		int boardW = 5 * BW + 4 * 5;
		int myY = fy + fh - myh - 6;
		int bx = fx + (fw - boardW) / 2, by = compact ? sy + oh + (myY - sy - oh - BH) / 2 : fy + 70;
		Theme.beginBatch();
		for (int i = 0; i < 5; i++) {
			if (i >= game.board().size()) Theme.card(g, bx + i * (BW + 5), by, BW, BH, 3, 0x22000000, 0x332A6B55);
		}
		Theme.endBatch(g);
		for (int i = 0; i < game.board().size(); i++) {
			Cards.card(HoldemSession.drawCard(game.board().get(i)), true, bx + i * (BW + 5), by, BW, BH, 1f);
		}

		// my seat at the bottom
		if (me != null) drawSeatBox(g, me, fx + (fw - 200) / 2, myY, 200, myh, now, true);
		Cards.flush(g, font);
		seatTexts(g, others, sx0, sy, sw, now);
		if (me != null) seatText(g, me, fx + (fw - 200) / 2, myY, 200, now, true);

		String potLine = game.phase() == Phase.BETTING ? "Pot " + game.pot() : "";
		int side = (fw - boardW) / 2 - 14;
		if (compact) Theme.text(g, font, potLine, bx - 10 - font.width(potLine), by + BH / 2 - 4, Theme.AMBER);
		else Theme.textCentered(g, font, potLine, fx + fw / 2, by - 11, Theme.AMBER);
		String center = switch (game.phase()) {
			case WAITING -> "Shuffling up...";
			case BETTING -> game.isMyTurn() ? "Your turn" : spectating() || me == null ? game.toAct() + " to act" : "Waiting for " + game.toAct();
			case RESULT -> compact ? "Next hand soon" : game.resultLine(); // the action bar has the whole line
			case OVER -> game.tableWinner().isEmpty() ? "The table closed" : game.tableWinner() + " won the table!";
		};
		int ccol = game.phase() == Phase.RESULT || game.phase() == Phase.OVER ? Theme.AMBER : game.isMyTurn() ? Theme.GREEN : FELT_TEXT;
		if (compact) Theme.text(g, font, Theme.fit(font, center, side), bx + boardW + 10, by + BH / 2 - 4, ccol);
		else Theme.textCentered(g, font, Theme.fit(font, center, fw - 20), fx + fw / 2, by + BH + 6, ccol);

		drawControls(g, me);
	}

	private void drawSeatBox(Gfx g, Seat s, int x, int y, int w, int h, long now, boolean mine) {
		boolean turn = game.phase() == Phase.BETTING && s.name().equalsIgnoreCase(game.toAct());
		boolean out = s.left() || !s.inHand() && game.phase() != Phase.WAITING;
		Theme.beginBatch();
		int edge = turn ? Theme.GREEN : s.folded() || out ? Theme.lerp(SEAT_EDGE, SEAT, 0.5f) : SEAT_EDGE;
		Theme.card(g, x, y, w, h, 8, Theme.alpha(SEAT, out || s.folded() ? 0.6f : 0.92f), edge);
		if (turn) {
			float f = Math.min(1f, game.turnLeft() / 30000f);
			Theme.roundRect(g, x + 4, y + h - 4, Math.max(2, Math.round((w - 8) * f)), 2, 1, f < 0.3f ? Theme.RED : Theme.GREEN);
		}
		if (s.name().equalsIgnoreCase(game.button())) {
			Theme.dot(g, x + w - 9, y + 9, 5, 0xFFF2F2F2);
		}
		if (s.bet() > 0 && !mine) Theme.dot(g, x + w - 9, y + h - (compact ? 10 : 12), 4, ACCENT);
		Theme.endBatch(g);
		// cards: my own big and face up; others face down until the showdown
		List<Integer> cards = s.cards();
		int cw = mine ? CW : compact ? 13 : 16, chh = mine ? CH : compact ? 18 : 22;
		int cx = mine ? x + w - 2 * cw - 30 : x + 6, cy = mine ? y + (h - chh) / 2 : y + h - chh - (compact ? 4 : 6);
		for (int i = 0; i < cards.size(); i++) {
			int c = cards.get(i);
			if (s.folded() && !mine) continue;
			Cards.card(c < 0 ? 0 : HoldemSession.drawCard(c), c >= 0, cx + i * (cw + 3), cy, cw, chh, 1f);
		}
	}

	private void seatTexts(Gfx g, List<Seat> others, int sx0, int sy, int sw, long now) {
		for (int i = 0; i < others.size(); i++) seatText(g, others.get(i), sx0 + i * (sw + 8), sy, sw, now, false);
	}

	private void seatText(Gfx g, Seat s, int x, int y, int w, long now, boolean mine) {
		boolean dealer = s.name().equalsIgnoreCase(game.button());
		if (dealer) Theme.textCentered(g, font, "D", x + w - 9, y + 5, 0xFF15171C);
		int tx = mine ? x + 8 : x + 6;
		String name = mine ? "You" : s.name();
		Theme.text(g, font, Theme.fit(font, name, w - 24), tx, y + (compact && mine ? 4 : 5), s.folded() || s.left() ? Theme.TEXT_FAINT : Theme.TEXT);
		String status = s.left() ? "left" : s.allin() ? "All in" : s.folded() && s.inHand() ? "Folded" : !s.inHand() && s.stack() == 0 && game.hand() > 0 ? "Out" : s.stack() + " chips";
		int scol = s.allin() ? Theme.AMBER : Theme.TEXT_DIM;
		if (mine) {
			Theme.text(g, font, Theme.fit(font, status, w - 2 * CW - 40), tx, y + (compact ? 15 : 17), scol);
			if (s.bet() > 0) Theme.text(g, font, "Bet " + s.bet(), tx, y + (compact ? 26 : 28), ACCENT);
		} else {
			int sx = x + 6 + 2 * (compact ? 16 : 19) + 4;
			Theme.text(g, font, Theme.fit(font, status, x + w - 6 - sx), sx, y + (compact ? 14 : 22), scol);
			if (s.bet() > 0) {
				String b = String.valueOf(s.bet());
				Theme.text(g, font, b, x + w - 16 - font.width(b), y + oh - (compact ? 14 : 16), ACCENT);
			}
		}
	}

	// ----- the action bar -----

	private void drawControls(Gfx g, Seat me) {
		int by = py + ph - 32;
		int cx = px + pw / 2;
		if (session.isEnded()) {
			Theme.text(g, font, Theme.fit(font, session.endReason(), pw / 2 - 70), px + 16, by + 6, game.tableWinner().isEmpty() ? Theme.RED : Theme.AMBER);
			backToMenuButton(g, cx, by);
			return;
		}
		if (spectating() || me == null) {
			Theme.textCentered(g, font, Theme.fit(font, game.statusLine(), pw - 40), cx, by + 6, Theme.TEXT_DIM);
			return;
		}
		if (!game.isMyTurn()) {
			String t = me.folded() && me.inHand() && game.phase() == Phase.BETTING ? "You folded this hand" : game.statusLine();
			Theme.textCentered(g, font, Theme.fit(font, t, pw - 40), cx, by + 6, Theme.TEXT_DIM);
			return;
		}
		int toCall = game.toCall();
		int min = game.minRaiseTo(), max = game.maxRaiseTo();
		boolean canRaise = max > game.currentBet() && max > toCall + me.bet();
		if (raiseTo < min || raiseTo > max) raiseTo = Math.min(min, max);
		int step = Math.max(10, min - game.currentBet());

		int gap = 6;
		int foldW = 46, callW = 76, minusW = 16, fieldW = 48, raiseW = 62, allW = 50;
		int total = foldW + callW + minusW * 2 + fieldW + 4 + raiseW + allW + gap * 4;
		int x = cx - total / 2;
		button(g, "fold", "Fold", x, by, foldW, 20, UiScreen.Style.DANGER, true, game::fold);
		x += foldW + gap;
		String call = toCall > 0 ? (toCall >= me.stack() ? "Call all in" : "Call " + toCall) : "Check";
		button(g, "call", call, x, by, callW, 20, UiScreen.Style.SECONDARY, true, game::checkOrCall);
		x += callW + gap;
		button(g, "minus", "-", x, by, minusW, 20, UiScreen.Style.SECONDARY, canRaise && raiseTo > min, () -> raiseTo = Math.max(min, raiseTo - step));
		x += minusW + 2;
		// the raise amount: click it to type any amount between the minimum raise and all in
		amountField(g, "raise", x, by + 2, fieldW, 16, raiseTo, max, canRaise, v -> raiseTo = Math.max(Math.min(min, max), Math.min(max, v)));
		x += fieldW + 2;
		button(g, "plus", "+", x, by, minusW, 20, UiScreen.Style.SECONDARY, canRaise && raiseTo < max, () -> raiseTo = Math.min(max, raiseTo + step));
		x += minusW + gap;
		String r = raiseTo >= max ? "All in" : game.currentBet() == 0 ? "Bet" : "Raise";
		button(g, "raise", r, x, by, raiseW, 20, UiScreen.Style.SUCCESS, canRaise, () -> game.raiseTo(raiseTo));
		x += raiseW + gap;
		button(g, "allin", "All in", x, by, allW, 20, UiScreen.Style.PRIMARY, true, game::allIn);
	}

	/** The menu tile's icon: two cards with a chip. */
	public static void drawIcon(Gfx g, int cx, int cy, int size) {
		int cw = Math.max(5, size * 7 / 15), ch = Math.max(7, size * 10 / 15);
		Theme.beginBatch();
		Theme.card(g, cx - cw + 1, cy - ch / 2 - 1, cw, ch, 2, 0xFFF7F6F1, 0xFFB9BEC8);
		Theme.card(g, cx - 1, cy - ch / 2 + 1, cw, ch, 2, 0xFFF7F6F1, 0xFFB9BEC8);
		Theme.dot(g, cx - cw / 2 + 1, cy - 1, Math.max(1, size / 12), 0xFF1E2128);
		Theme.dot(g, cx + cw / 2 - 1, cy + 1, Math.max(1, size / 12), 0xFFD63B45);
		Theme.dot(g, cx + cw / 2 + 2, cy + ch / 2, Math.max(2, size / 6), ACCENT);
		Theme.endBatch(g);
	}
}
