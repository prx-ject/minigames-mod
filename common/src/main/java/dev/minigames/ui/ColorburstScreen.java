package dev.minigames.ui;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import com.mojang.blaze3d.platform.InputConstants;

import dev.minigames.MinigamesClient;
import dev.minigames.game.ColorburstRules;
import dev.minigames.game.ColorburstRules.Table;
import dev.minigames.game.ColorburstSession;
import dev.minigames.game.ColorburstSession.Phase;
import dev.minigames.game.ColorburstSession.Seat;
import dev.minigames.mc.Gfx;
import dev.minigames.mc.KeyEvent;

/**
 * The Colorburst table: the other players across the top, the draw and discard piles in the middle,
 * your hand along the bottom. Click a card that fits to play it (a wild asks for a colour first).
 * Spectators see every hand face up.
 */
public final class ColorburstScreen extends GameScreenBase {
	private static final int TABLE = 0xFF101318, TABLE_EDGE = 0xFF20242E;
	private static final int CW = 28, CH = 40, MW = 14, MH = 20, PW = 30, PH = 42;

	private final ColorburstSession game;
	private int px, py, pw, ph, fx, fy, fw, fh;
	/** A wild waiting for its colour, or -1. */
	private int picking = -1;
	/** "Last card!" pressed: goes with my next play. */
	private boolean calling;

	public ColorburstScreen(ColorburstSession session) {
		super(session);
		this.game = session;
	}

	@Override
	protected void init() {
		pw = Math.min(480, width - 24);
		ph = Math.min(300, height - 24);
		px = (width - pw) / 2;
		py = (height - ph) / 2;
		fx = px + 12;
		fy = py + 34;
		fw = pw - 24;
		fh = ph - 34 - 10;
	}

	@Override
	protected void drawContents(Gfx g) {
		long now = MinigamesClient.now();
		panel(px, py, pw, ph);
		Table t = game.table();
		if (!game.canCall()) calling = false;
		if (picking >= 0 && !game.canPlay(picking)) picking = -1;

		Theme.beginBatch();
		Theme.panel(g, px, py, pw, ph, 14);
		Theme.card(g, fx, fy, fw, fh, 12, TABLE, TABLE_EDGE);
		Theme.endBatch(g);

		// header
		Theme.textScaled(g, font, "Colorburst", px + 16, py + 12, 1.35f, Theme.TEXT);
		String sub = (game.stacking() ? "Stacking on" : "Stacking off") + (game.round() > 1 ? "  ·  game " + game.round() : "");
		int subX = px + 16 + Math.round(font.width("Colorburst") * 1.35f) + 10;
		Theme.text(g, font, sub, subX, py + 15, Theme.TEXT_FAINT);
		String status = game.isEnded() ? "" : game.statusLine();
		int stW = pw - (subX - px) - font.width(sub) - 90;
		if (!status.isEmpty() && stW > 30) {
			String st = Theme.fit(font, status, stW);
			Theme.text(g, font, st, px + pw - 16 - 50 - 10 - font.width(st), py + 15, game.isMyTurn() ? Theme.GREEN : Theme.TEXT_DIM);
		}
		button(g, "leave", session.isEnded() ? "Close" : "Leave", px + pw - 16 - 50, py + 10, 50, 16, UiScreen.Style.DANGER, true, this::leaveMatch);

		if (t == null) {
			// first deal: everyone is still exchanging seeds
			String dots = ".".repeat((int) ((now / 400) % 4));
			Theme.textCentered(g, font, "Shuffling the deck" + dots, fx + fw / 2, fy + fh / 2 - 8, Theme.TEXT_DIM);
			Theme.textCentered(g, font, "Every player adds a secret seed so nobody can stack the deck", fx + fw / 2, fy + fh / 2 + 6, Theme.TEXT_FAINT);
			if (session.isEnded()) drawEnded(g);
			return;
		}

		int view = game.meIndex() >= 0 ? game.meIndex() : 0;
		List<Seat> seats = game.seats();
		drawOpponents(g, t, seats, view, now);
		int handY = py + ph - 12 - CH;
		drawMiddle(g, t, now, handY);
		drawHand(g, t, seats, view, handY, now);
		if (picking >= 0) drawPicker(g, handY);

		if (session.isEnded()) drawEnded(g);
		else if (game.phase() == Phase.OVER) drawOver(g);
		else if (game.phase() == Phase.SEEDING) {
			int w = 170, h = 34;
			int x = fx + (fw - w) / 2, y = fy + (fh - h) / 2;
			Theme.card(g, x, y, w, h, 10, Theme.PANEL, Theme.PANEL_EDGE);
			Theme.textCentered(g, font, "Shuffling for the next game" + ".".repeat((int) ((now / 400) % 4)), x + w / 2, y + 13, Theme.TEXT_DIM);
		}
	}

	// ----- the other players -----

	private void drawOpponents(Gfx g, Table t, List<Seat> seats, int view, long now) {
		int n = seats.size();
		int others = n - 1;
		if (others <= 0) return;
		int y = fy + 6, h = 50;
		int slotW = (fw - 12) / others;
		boolean faceUp = spectating();
		float pulse = 0.5f + 0.5f * (float) Math.sin(now / 260.0);
		int[] xs = new int[others];
		Theme.beginBatch();
		for (int k = 0; k < others; k++) {
			int i = (view + 1 + k) % n;
			Seat s = seats.get(i);
			int x = fx + 6 + k * slotW;
			xs[k] = x;
			boolean turn = game.turnIndex() == i;
			int edge = !s.active() ? Theme.SURFACE_EDGE : turn ? Theme.lerp(Theme.SURFACE_EDGE, Theme.AMBER, 0.55f + 0.45f * pulse) : Theme.SURFACE_EDGE;
			Theme.card(g, x + 2, y, slotW - 4, h, 8, s.active() ? Theme.SURFACE : 0xFF15171C, edge);
			if (t.called(i)) Theme.card(g, x + slotW - 4 - 6 - font.width("Last card!") - 8, y + 4, font.width("Last card!") + 8, 11, 5, 0xFF3A2E12, Theme.AMBER);
		}
		Theme.endBatch(g);

		// everyone's cards: backs for players, faces for spectators (corner labels only)
		ColorCards.begin();
		for (int k = 0; k < others; k++) {
			int i = (view + 1 + k) % n;
			List<Integer> hand = sorted(t.hand(i));
			int kc = hand.size();
			if (kc == 0) continue;
			int room = slotW - 24 - MW;
			int step = kc <= 1 ? 0 : Math.max(2, Math.min(faceUp ? 10 : 7, room / (kc - 1)));
			int shown = Math.min(kc, room / Math.max(1, step) + 1);
			int cx = xs[k] + 12;
			for (int c = 0; c < shown; c++) ColorCards.card(hand.get(c), faceUp, cx + c * step, y + 17, MW, MH, 0, false, true);
		}
		ColorCards.flush(g, font);

		for (int k = 0; k < others; k++) {
			int i = (view + 1 + k) % n;
			Seat s = seats.get(i);
			int x = xs[k];
			int nameColor = !s.active() ? Theme.TEXT_FAINT : game.turnIndex() == i ? Theme.AMBER : Theme.TEXT;
			String count = s.active() ? t.hand(i).size() + (t.hand(i).size() == 1 ? " card" : " cards") : "left";
			int roomName = slotW - 20 - (t.called(i) ? font.width("Last card!") + 12 : 0);
			Theme.text(g, font, Theme.fit(font, s.name(), roomName), x + 10, y + 6, nameColor);
			if (t.called(i)) Theme.text(g, font, "Last card!", x + slotW - 4 - 6 - font.width("Last card!") - 4, y + 6, Theme.AMBER);
			Theme.text(g, font, count, x + 10, y + h - 10, Theme.TEXT_FAINT);
			if (s.wins() > 0) {
				String w = s.wins() + (s.wins() == 1 ? " win" : " wins");
				Theme.text(g, font, w, x + slotW - 10 - font.width(w), y + h - 10, Theme.TEXT_FAINT);
			}
		}
	}

	// ----- piles, colour, last move and the buttons -----

	private void drawMiddle(Gfx g, Table t, long now, int handY) {
		int top = fy + 6 + 50 + 6;
		int bottom = handY - 8;
		int cy = top + (bottom - top) / 2;
		int cx = fx + fw / 2 - 20;
		int dx = cx - PW - 8, dy = cy - PH / 2 - 6;
		int tx = cx + 8, ty = dy;
		int col = ColorCards.color(t.color());
		float pulse = 0.5f + 0.5f * (float) Math.sin(now / 300.0);

		// a glow in the colour to match, behind the discard pile
		Theme.beginBatch();
		Theme.roundRect(g, tx - 7, ty - 7, PW + 14, PH + 14, 10, Theme.alpha(col, 0.10f + 0.05f * pulse));
		Theme.roundRect(g, tx - 4, ty - 4, PW + 8, PH + 8, 8, Theme.alpha(col, 0.16f));
		Theme.endBatch(g);

		// draw pile (a couple of offset backs make it look stacked) and the discard pile
		ColorCards.begin();
		boolean canDraw = game.canDraw();
		float hv = hoverAnim("cb:pile", canDraw && isHovered(dx, dy, PW, PH));
		int depth = Math.min(3, t.drawPileSize() / 25 + (t.drawPileSize() > 0 ? 1 : 0));
		for (int k = depth - 1; k >= 0; k--) ColorCards.card(0, false, dx + k, dy + k - Math.round(hv * 2) * (k == 0 ? 1 : 0), PW, PH, k == 0 ? hv : 0, false, false);
		List<Integer> discard = t.discard();
		if (discard.size() > 1) ColorCards.card(discard.get(discard.size() - 2), true, tx + 2, ty + 1, PW, PH, 0, true, false);
		ColorCards.flush(g, font);
		ColorCards.begin();
		float land = 1 - Theme.easeOut((now - game.topAt()) / 220f);
		ColorCards.card(t.top(), true, tx, ty - land * 8, PW, PH, 0, false, false);
		ColorCards.flush(g, font);
		if (canDraw) clickable(dx, dy, PW, PH, game::draw);

		// under the piles: the colour to match, the deck size and the order of play
		String colName = ColorburstRules.COLOR_NAMES[t.color()];
		int lw = font.width(colName) + 14;
		Theme.beginBatch();
		Theme.card(g, tx + PW / 2 - lw / 2, ty + PH + 6, lw, 12, 6, Theme.lerp(Theme.SURFACE, col, 0.18f), col);
		Theme.endBatch(g);
		Theme.textCentered(g, font, colName, tx + PW / 2, ty + PH + 8, Theme.lerp(col, 0xFFFFFFFF, 0.3f));
		Theme.textCentered(g, font, String.valueOf(t.drawPileSize()), dx + PW / 2, dy + PH + 8, Theme.TEXT_FAINT);

		// direction and stack, on the left of the piles
		int lx = fx + 12;
		String dir = t.direction() > 0 ? "Order  >>" : "Order  <<";
		Theme.text(g, font, dir, lx, cy - 14, Theme.TEXT_DIM);
		if (t.pending() > 0) {
			float pop = 1f + 0.15f * pulse;
			Theme.textScaled(g, font, "+" + t.pending(), lx, cy - 2, 1.6f * pop / 1.15f, Theme.AMBER);
			Theme.text(g, font, "waiting", lx + Math.round(font.width("+" + t.pending()) * 1.6f) + 4, cy + 2, Theme.lerp(Theme.AMBER, Theme.TEXT_FAINT, 0.4f));
		}

		// the last move, under everything in the middle
		String last = game.lastMoveText();
		if (!last.isEmpty()) {
			float fresh = 1 - Theme.clamp((now - game.lastMoveAt() - 1500) / 1500f);
			int color = Theme.lerp(Theme.TEXT_DIM, Theme.TEXT, fresh);
			if (last.contains("Last card!\": +2")) color = Theme.lerp(Theme.TEXT_DIM, Theme.AMBER, Math.max(0.5f, fresh));
			if (bottom - 9 >= ty + PH + 20) {
				Theme.textCentered(g, font, Theme.fit(font, last, fw - 24), fx + fw / 2, bottom - 9, color);
			} else {
				// short window: no room under the piles, so it goes on the left under the order of play
				int lineY = cy + (t.pending() > 0 ? 16 : 0);
				int maxLines = Math.max(1, Math.min(3, (handY - 4 - lineY) / 10));
				for (String line : Theme.wrap(font, last, dx - 8 - lx, maxLines)) {
					Theme.text(g, font, line, lx, lineY, color);
					lineY += 10;
				}
			}
		}

		// my buttons, on the right
		if (spectating() || game.meIndex() < 0 || game.phase() != Phase.PLAYING || session.isEnded()) return;
		int bw = 84, bx = fx + fw - 10 - bw, by = cy - 26;
		if (game.isMyTurn()) {
			if (game.canTake()) {
				button(g, "cb:take", "Take " + t.pending(), bx, by, bw, 18, UiScreen.Style.DANGER, true, game::take);
			} else if (game.canPass()) {
				button(g, "cb:pass", "Keep it", bx, by, bw, 18, UiScreen.Style.SECONDARY, true, game::pass);
			} else {
				button(g, "cb:draw", "Draw", bx, by, bw, 18, t.hasPlay(game.meIndex()) ? UiScreen.Style.SECONDARY : UiScreen.Style.PRIMARY, game.canDraw(),
						game::draw);
			}
			boolean can = game.canCall();
			button(g, "cb:call", calling ? "Last card! (on)" : "Last card!", bx, by + 24, bw, 18, calling ? UiScreen.Style.SUCCESS : UiScreen.Style.SECONDARY,
					can, () -> calling = !calling);
			if (can && !calling && isHovered(bx, by + 24, bw, 18)) hoverHint = "Say it before playing your second-last card, or the next move makes you draw 2";
			if (game.canPass()) Theme.textCentered(g, font, "or play the card you drew", bx + bw / 2, by + 48, Theme.TEXT_FAINT);
		} else {
			int turn = game.turnIndex();
			String who = turn >= 0 ? game.seats().get(turn).name() : "";
			Theme.textCentered(g, font, Theme.fit(font, "Waiting for " + who + ".".repeat((int) ((now / 400) % 4)), bw + 16), bx + bw / 2, by + 5,
					Theme.TEXT_FAINT);
		}
	}

	private String hoverHint;

	// ----- my hand (or, for spectators, the first player's) -----

	private void drawHand(Gfx g, Table t, List<Seat> seats, int view, int handY, long now) {
		Seat s = seats.get(view);
		List<Integer> hand = sorted(t.hand(view));
		int k = hand.size();
		int avail = fw - 24;
		int step = k <= 1 ? 0 : Math.min(CW + 4, (avail - CW) / (k - 1));
		int total = CW + (k - 1) * step;
		int x0 = fx + (fw - total) / 2;
		boolean mine = !spectating() && game.meIndex() == view;
		boolean myTurn = mine && game.isMyTurn();

		// name and count to the left of the hand
		String label = (mine ? "You" : s.name()) + "  ·  " + k + (k == 1 ? " card" : " cards");
		if (t.called(view)) label += "  ·  Last card!";
		Theme.text(g, font, Theme.fit(font, label, fw - 24), fx + 12, handY - 11, myTurn ? Theme.GREEN : t.called(view) ? Theme.AMBER : Theme.TEXT_DIM);
		if (myTurn) {
			float pulse = 0.5f + 0.5f * (float) Math.sin(now / 300.0);
			Theme.roundRect(g, x0 - 6, handY + CH - 1, total + 12, 2, 1, Theme.alpha(Theme.GREEN, 0.4f + 0.4f * pulse));
		}

		// which card is under the mouse (the later one wins where they overlap)
		int hovered = -1;
		for (int i = k - 1; i >= 0; i--) {
			int cx = x0 + i * step;
			int w = i == k - 1 ? CW : Math.max(step, 1);
			if (isHovered(cx, handY - 8, w, CH + 8)) {
				hovered = i;
				break;
			}
		}
		for (int i = 0; i < k; i++) {
			int card = hand.get(i);
			boolean playable = myTurn && game.canPlay(card);
			float hv = hoverAnim("cb:card:" + card, playable && hovered == i);
			float lift = (playable ? 4 : 0) + hv * 3;
			boolean dimmed = myTurn && !playable;
			ColorCards.begin();
			ColorCards.card(card, true, x0 + i * step, handY - lift, CW, CH, playable ? 0.5f + 0.5f * hv : 0, dimmed, false);
			ColorCards.flush(g, font);
			if (playable && picking < 0) {
				clickable(x0 + i * step, handY - 8, CW, CH + 8, () -> {
					if (ColorburstRules.isWild(card)) picking = card;
					else {
						game.play(card, -1, calling);
						calling = false;
					}
				});
			}
		}
		if (hoverHint != null) {
			int w = font.width(hoverHint) + 12;
			int hx = Math.max(4, Math.min(mouseX - w / 2, width - w - 4)), hy = mouseY - 20;
			Theme.card(g, hx, hy, w, 14, 6, Theme.TOOLTIP, Theme.SURFACE_EDGE);
			Theme.text(g, font, hoverHint, hx + 6, hy + 3, Theme.TEXT_DIM);
			hoverHint = null;
		}
	}

	/** Hand order for showing: by colour (wilds last), then number. */
	private static List<Integer> sorted(List<Integer> hand) {
		List<Integer> out = new ArrayList<>(hand);
		out.sort(Comparator.comparingInt((Integer c) -> ColorburstRules.color(c)).thenComparingInt(ColorburstRules::value).thenComparingInt(c -> c));
		return out;
	}

	// ----- the colour picker for a wild -----

	private void drawPicker(Gfx g, int handY) {
		int r = 10, gap = 8;
		int w = 4 * r * 2 + 3 * gap + 20, h = 44;
		int x = fx + (fw - w) / 2, y = handY - h - 14;
		// a click anywhere else puts the wild back
		clickable(-10000, -10000, 30000, 30000, () -> picking = -1);
		Theme.beginBatch();
		Theme.shadow(g, x, y, w, h, 10, 0.9f);
		Theme.card(g, x, y, w, h, 10, Theme.PANEL, Theme.EDGE_HOVER);
		float[] hv = new float[4];
		for (int i = 0; i < 4; i++) {
			int cx = x + 10 + r + i * (r * 2 + gap), cy = y + 26;
			hv[i] = hoverAnim("cb:pick:" + i, isHovered(cx - r, cy - r, r * 2, r * 2));
			int lift = Math.round(hv[i] * 2);
			Theme.dot(g, cx, cy - lift, r + 2, Theme.alpha(ColorCards.COLORS[i], 0.25f * hv[i]));
			Theme.dot(g, cx, cy - lift, r, Theme.lerp(Theme.lerp(ColorCards.COLORS[i], 0xFF000000, 0.15f), ColorCards.COLORS[i], hv[i]));
		}
		Theme.endBatch(g);
		Theme.textCentered(g, font, "Pick a colour", x + w / 2, y + 6, Theme.TEXT_DIM);
		for (int i = 0; i < 4; i++) {
			int cx = x + 10 + r + i * (r * 2 + gap), cy = y + 26;
			final int color = i;
			final int card = picking;
			clickable(cx - r, cy - r, r * 2, r * 2, () -> {
				game.play(card, color, calling);
				calling = false;
				picking = -1;
			});
			if (hv[i] > 0.5f) {
				String n = ColorburstRules.COLOR_NAMES[i];
				Theme.textCentered(g, font, n, cx, y + h + 3, ColorCards.COLORS[i]);
			}
		}
	}

	// ----- end of a game / of the match -----

	private void drawOver(Gfx g) {
		long since = MinigamesClient.now() - game.overAt();
		if (since < 500) return; // let the last card land first
		int w = 220, h = 92;
		int x = fx + (fw - w) / 2, y = fy + 62 + 4;
		boolean won = game.meIndex() >= 0 && game.resultText().startsWith("You");
		Theme.beginBatch();
		Theme.shadow(g, x, y, w, h, 12, 0.9f);
		Theme.card(g, x, y, w, h, 12, Theme.PANEL, won ? Theme.lerp(Theme.PANEL_EDGE, Theme.GREEN, 0.6f) : Theme.PANEL_EDGE);
		Theme.endBatch(g);
		statusText(g, game.resultText(), won ? Theme.GREEN : Theme.TEXT, true, game.overAt() + 500, x + w / 2, y + 12, w - 20);
		// everyone's wins at this table
		List<String> tally = new ArrayList<>();
		for (Seat s : game.seats()) {
			if (s.active() || s.wins() > 0) tally.add((s.name().equalsIgnoreCase(game.me()) && !spectating() ? "You" : s.name()) + " " + s.wins());
		}
		Theme.textCentered(g, font, Theme.fit(font, "Wins:  " + String.join("   ", tally), w - 20), x + w / 2, y + 32, Theme.TEXT_FAINT);

		int by = y + h - 30;
		if (spectating()) {
			Theme.textCentered(g, font, game.othersWantRematch() ? "A new game was asked for" : "Waiting for a new game", x + w / 2, by + 6, Theme.TEXT_FAINT);
			return;
		}
		String label;
		UiScreen.Style style;
		boolean iWant = game.iWantRematch();
		if (iWant) {
			List<String> waiting = game.rematchWaitingOn();
			label = waiting.isEmpty() ? "Starting..." : "Waiting for " + String.join(", ", waiting);
			style = UiScreen.Style.SECONDARY;
		} else if (game.othersWantRematch()) {
			label = "Play again (they're in)";
			style = UiScreen.Style.SUCCESS;
		} else {
			label = "Play again";
			style = UiScreen.Style.PRIMARY;
		}
		int bw = w - 40;
		button(g, "rematch", Theme.fit(font, label, bw - 12), x + 20, by, bw, 20, style, !iWant, game::requestRematch);
		if (game.othersWantRematch() && !iWant) Theme.textCentered(g, font, "Someone wants another game", x + w / 2, by - 12, Theme.TEXT_DIM);
	}

	private void drawEnded(Gfx g) {
		int w = 240, h = 60;
		int x = fx + (fw - w) / 2, y = fy + (fh - h) / 2;
		Theme.beginBatch();
		Theme.shadow(g, x, y, w, h, 12, 0.9f);
		Theme.card(g, x, y, w, h, 12, Theme.PANEL, Theme.lerp(Theme.PANEL_EDGE, Theme.RED, 0.4f));
		Theme.endBatch(g);
		Theme.textCentered(g, font, Theme.fit(font, session.endReason(), w - 20), x + w / 2, y + 10, Theme.RED);
		backToMenuButton(g, x + w / 2, y + h - 28);
	}

	@Override
	public boolean keyPressed(KeyEvent event) {
		if (event.key() == InputConstants.KEY_ESCAPE && picking >= 0) {
			picking = -1;
			return true;
		}
		return super.keyPressed(event);
	}
}
