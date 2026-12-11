package dev.minigames.ui;

import java.util.List;

import com.mojang.blaze3d.platform.InputConstants;

import dev.minigames.ChipWallet;
import dev.minigames.HiLo;
import dev.minigames.MinigamesClient;
import dev.minigames.game.HoldemSession;
import dev.minigames.mc.Gfx;
import dev.minigames.mc.KeyEvent;

/**
 * Hi-Lo: bet, then call each next card higher (or the same) or lower (or the same); aces are high. The
 * relay deals and judges (see {@link HiLo}). H / Up and L / Down guess, S skips, C or Space cashes out.
 */
public final class HiLoScreen extends UiScreen {
	public static final int ACCENT = 0xFF5CC8FF;
	private static final int FELT = 0xFF173A2E, FELT_EDGE = 0xFF2F6B55;
	private static final long FLIP_MS = 260;

	/** CI screenshot check only: draw without the relay, with 1000 chips. */
	public static boolean preview;

	private static int pendingBet = 50;
	private int shownCount = -1;
	private long flipAt;

	public HiLoScreen() {
		super("Hi-Lo");
		shownCount = hilo().cards().size();
	}

	private static HiLo hilo() {
		return MinigamesClient.state().hilo();
	}

	private static ChipWallet wallet() {
		return MinigamesClient.state().wallet();
	}

	@Override
	protected void drawContents(Gfx g) {
		int[] f = casinoFrame(g, "Hi-Lo", "Casino  ·  higher or lower, aces high", 460, 270);
		int px = f[0], py = f[1], pw = f[2], ph = f[3];
		if (!preview && casinoOffline(g, "Hi-Lo", px, py, pw, ph)) return;
		int side = Math.max(140, Math.min(165, Math.round(pw * 0.37f)));
		drawTable(g, px + 14, py + 44, pw - 28 - side - 14, ph - 44 - 12);
		drawSide(g, px + pw - 14 - side, py + 46, side, py + ph - 12);
	}

	// ----- the table -----

	private void drawTable(Gfx g, int x, int y, int w, int h) {
		HiLo hl = hilo();
		long now = MinigamesClient.now();
		List<Integer> cards = hl.cards();
		if (cards.size() != shownCount) {
			if (cards.size() > Math.max(0, shownCount)) flipAt = now;
			shownCount = cards.size();
		}
		Theme.bevel(g, x, y, w, h, 6, FELT, FELT_EDGE);

		int cw = Math.max(34, Math.min(52, w / 5)), chh = Math.round(cw * 1.4f);
		int cx = x + w / 2 - cw / 2, cy = y + Math.max(18, (h - chh) / 2 - 18);
		int card = hl.card();
		String top = hl.playing() || hl.state() != HiLo.State.NONE ? String.format("%.2fx", hl.mult()) : "";
		if (!top.isEmpty()) Theme.textCentered(g, font, top, x + w / 2, cy - 12, hl.state() == HiLo.State.LOST ? Theme.RED : 0xFFFFD770);

		Cards.begin();
		// the deck on the left, the card on show in the middle
		int dx = cx - cw - 18;
		if (dx > x + 4) {
			Cards.card(0, false, dx + 2, cy + 2, cw, chh, 1f);
			Cards.card(0, false, dx, cy, cw, chh, 1f);
		}
		if (card >= 0) {
			float t = Math.min(1f, (now - flipAt) / (float) FLIP_MS);
			if (t < 0.5f) Cards.card(0, false, cx, cy, cw, chh, 1 - t * 2);
			else Cards.card(HoldemSession.drawCard(card), true, cx, cy, cw, chh, t * 2 - 1);
		} else {
			Cards.card(0, false, cx, cy, cw, chh, 1f);
		}
		// the cards before it, newest on the right
		int sw = Math.max(16, cw / 2), sh = Math.round(sw * 1.4f), gap = 3;
		int fit = Math.max(0, (w - 16) / (sw + gap));
		int n = Math.min(fit, Math.max(0, cards.size() - 1));
		int sy = y + h - sh - 8;
		int sx0 = x + w / 2 - (n * (sw + gap) - gap) / 2;
		for (int i = 0; i < n; i++) {
			int c = cards.get(cards.size() - 1 - n + i);
			Cards.card(HoldemSession.drawCard(c), true, sx0 + i * (sw + gap), sy, sw, sh, 1f);
		}
		Cards.flush(g, font);

		String line;
		int color = 0xFFCFE3DA;
		switch (hl.state()) {
			case PLAYING -> line = hl.wins() == 0 ? "Higher or lower?" : hl.wins() + " right  ·  cash out " + hl.cashValue();
			case LOST -> {
				line = "Wrong call. You lose " + hl.bet();
				color = Theme.RED;
			}
			case CASHED -> {
				line = "Cashed out " + hl.payout() + " chips!";
				color = 0xFFFFD770;
			}
			default -> line = hl.busy() ? "Dealing..." : "Pick a bet and deal";
		}
		Theme.textCentered(g, font, Theme.fit(font, line, w - 8), x + w / 2, cy + chh + 8, color);
	}

	// ----- the side panel -----

	private void drawSide(Gfx g, int x, int y, int w, int bottom) {
		HiLo hl = hilo();
		int chips = preview ? 1000 : wallet().chips();
		y += chipsHeader(g, x, y, chips);
		boolean busy = hl.busy();
		if (!hl.playing()) {
			pendingBet = Math.max(0, Math.min(pendingBet, chips));
			y += betRow(g, "hilo", "BET", x, y, w, pendingBet, chips, !busy, v -> pendingBet = v);
			boolean ok = pendingBet >= 10 && pendingBet <= chips && !busy;
			button(g, "deal", pendingBet < 10 ? "Min bet 10" : "Deal  ·  " + pendingBet, x, y, w, 22, UiScreen.Style.SUCCESS, ok, this::deal);
			y += 30;
			Theme.text(g, font, Theme.fit(font, "Right calls multiply your bet", w), x, y, Theme.TEXT_FAINT);
			Theme.text(g, font, Theme.fit(font, "Cash out whenever you like", w), x, y + 10, Theme.TEXT_FAINT);
		} else {
			Theme.text(g, font, "BET " + hl.bet(), x, y, Theme.TEXT_FAINT);
			String now = String.format("NOW %.2fx", hl.mult());
			Theme.text(g, font, now, x + w - font.width(now), y, Theme.TEXT_DIM);
			y += 13;
			int r = HiLo.rank(hl.card());
			button(g, "hi", hl.hi() > 0 ? String.format("Higher or same  %.2fx", hl.hi()) : "Nothing is higher", x, y, w, 20,
					UiScreen.Style.PRIMARY, !busy && hl.hi() > 0, () -> hl.guess("hi"));
			y += 24;
			button(g, "lo", hl.lo() > 0 ? String.format("Lower or same  %.2fx", hl.lo()) : "Nothing is lower", x, y, w, 20,
					UiScreen.Style.SECONDARY, !busy && hl.lo() > 0, () -> hl.guess("lo"));
			y += 24;
			int half = (w - 4) / 2;
			button(g, "skip", "Skip card", x, y, half, 18, UiScreen.Style.GHOST, !busy, () -> hl.guess("skip"));
			button(g, "cash", hl.wins() > 0 ? "Cash " + hl.cashValue() : "Cash out", x + half + 4, y, w - half - 4, 18, UiScreen.Style.SUCCESS,
					!busy && hl.wins() > 0, hl::cashOut);
			y += 26;
			String odds = "Higher " + Math.round((13 - r) * 100 / 13f) + "%  ·  lower " + Math.round((r + 1) * 100 / 13f) + "%";
			Theme.text(g, font, Theme.fit(font, odds, w), x, y, Theme.TEXT_FAINT);
		}
		String err = MinigamesClient.state().recentError();
		if (!err.isEmpty()) Theme.text(g, font, Theme.fit(font, err, w), x, bottom - 10, Theme.RED);
	}

	private void deal() {
		int chips = wallet().chips();
		if (pendingBet >= 10 && pendingBet <= chips) {
			hilo().clear();
			hilo().start(pendingBet);
		}
	}

	@Override
	public boolean keyPressed(KeyEvent event) {
		if (editingAmount()) return super.keyPressed(event);
		HiLo hl = hilo();
		int k = event.key();
		if (hl.playing()) {
			if (k == InputConstants.KEY_H || k == InputConstants.KEY_UP) {
				hl.guess("hi");
				return true;
			}
			if (k == InputConstants.KEY_L || k == InputConstants.KEY_DOWN) {
				hl.guess("lo");
				return true;
			}
			if (k == InputConstants.KEY_S) {
				hl.guess("skip");
				return true;
			}
			if (k == InputConstants.KEY_C || k == InputConstants.KEY_SPACE) {
				hl.cashOut();
				return true;
			}
		} else if (k == InputConstants.KEY_SPACE) {
			deal();
			return true;
		}
		return super.keyPressed(event);
	}

	/** The menu tile's icon: two cards with an up and a down arrow. */
	public static void drawIcon(Gfx g, int cx, int cy, int size) {
		int w = Math.max(5, size * 9 / 20), h = Math.max(7, size * 13 / 20);
		Theme.beginBatch();
		Theme.card(g, cx - w - 1, cy - h / 2, w, h, 1, 0xFFF7F6F1, 0xFFB9BEC8);
		Theme.card(g, cx + 1, cy - h / 2, w, h, 1, 0xFFF7F6F1, 0xFFB9BEC8);
		int ax = cx - w / 2 - 1, bx = cx + 1 + w / 2;
		for (int i = 0; i < 3; i++) {
			g.fill(ax - i, cy - 2 + i, ax + i + 1, cy - 1 + i, 0xFF2BB673);
			g.fill(bx - i, cy + 2 - i, bx + i + 1, cy + 3 - i, 0xFFD63B45);
		}
		Theme.endBatch(g);
	}
}
