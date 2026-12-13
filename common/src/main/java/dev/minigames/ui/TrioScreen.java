package dev.minigames.ui;

import java.util.List;

import com.mojang.blaze3d.platform.InputConstants;

import dev.minigames.ChipWallet;
import dev.minigames.MinigamesClient;
import dev.minigames.Trio;
import dev.minigames.game.HoldemSession;
import dev.minigames.mc.Gfx;
import dev.minigames.mc.KeyEvent;

/**
 * Trio Poker, our three card poker: Ante (and an optional Pair Plus), see three cards, then Play or Fold.
 * The relay deals and settles (see {@link Trio}). P plays, F folds, Space deals.
 */
public final class TrioScreen extends UiScreen {
	public static final int ACCENT = 0xFF2BB673;
	private static final int FELT = 0xFF0F4D33, FELT_EDGE = 0xFF2A7A55, FELT_TEXT = 0xFFCFE3DA;
	private static final int[] PAIR_OPTIONS = {0, 10, 50, 100, 500};
	private static final long DEAL_MS = 140, FLIP_MS = 240;

	/** CI screenshot check only: draw without the relay, with 1000 chips. */
	public static boolean preview;

	private static int pendingAnte = 50;
	private static int pairIdx;

	public TrioScreen() {
		super("Trio Poker");
		bind(com.mojang.blaze3d.platform.InputConstants.KEY_SPACE, "Space", "deal", "play");
		bind(com.mojang.blaze3d.platform.InputConstants.KEY_P, "P", "play");
		bind(com.mojang.blaze3d.platform.InputConstants.KEY_F, "F", "fold");
		bind(com.mojang.blaze3d.platform.InputConstants.KEY_X, "X", "trio:clear");
	}

	private static Trio trio() {
		return MinigamesClient.state().trio();
	}

	private static ChipWallet wallet() {
		return MinigamesClient.state().wallet();
	}

	@Override
	protected void drawContents(Gfx g) {
		int[] f = casinoFrame(g, "Trio Poker", "Casino  ·  three cards vs the dealer", 470, 275);
		int px = f[0], py = f[1], pw = f[2], ph = f[3];
		if (!preview && casinoOffline(g, "Trio Poker", px, py, pw, ph)) return;
		int side = Math.max(140, Math.min(165, Math.round(pw * 0.36f)));
		drawTable(g, px + 14, py + 44, pw - 28 - side - 14, ph - 44 - 12);
		drawSide(g, px + pw - 14 - side, py + 46, side, py + ph - 12);
	}

	// ----- the table -----

	private void drawTable(Gfx g, int x, int y, int w, int h) {
		Trio t = trio();
		long now = MinigamesClient.now();
		Theme.bevel(g, x, y, w, h, 6, FELT, FELT_EDGE);
		int cw = Math.max(26, Math.min(40, (w - 40) / 4)), chh = Math.round(cw * 1.4f);
		int rowW = cw * 3 + 8 * 2;
		int cx = x + (w - rowW) / 2;
		int dy = y + 16, my = y + h - chh - 26;
		boolean done = t.state() == Trio.State.DONE;
		long since = now - t.changedAt();

		Theme.textCentered(g, font, done ? "DEALER  ·  " + t.dealerHand() + (t.played() && !t.qualifies() ? " (doesn't qualify)" : "") : "DEALER",
				x + w / 2, dy - 11, FELT_TEXT);
		Cards.begin();
		List<Integer> dealer = t.dealer(), mine = t.cards();
		for (int i = 0; i < 3; i++) {
			int cx0 = cx + i * (cw + 8);
			if (t.state() == Trio.State.NONE) {
				Cards.card(0, false, cx0, dy, cw, chh, 1f);
			} else if (done && i < dealer.size()) {
				float ft = Math.min(1f, (since - i * DEAL_MS) / (float) FLIP_MS);
				if (ft < 0.5f) Cards.card(0, false, cx0, dy, cw, chh, Math.max(0.04f, 1 - ft * 2));
				else Cards.card(HoldemSession.drawCard(dealer.get(i)), true, cx0, dy, cw, chh, ft * 2 - 1);
			} else {
				Cards.card(0, false, cx0, dy, cw, chh, 1f);
			}
		}
		for (int i = 0; i < 3 && i < mine.size(); i++) {
			int cx0 = cx + i * (cw + 8);
			float ft = done ? 1f : Math.min(1f, (since - i * DEAL_MS) / (float) FLIP_MS);
			if (ft < 0.5f) Cards.card(0, false, cx0, my, cw, chh, Math.max(0.04f, 1 - ft * 2));
			else Cards.card(HoldemSession.drawCard(mine.get(i)), true, cx0, my, cw, chh, ft * 2 - 1);
		}
		Cards.flush(g, font);
		if (!mine.isEmpty()) Theme.textCentered(g, font, "YOU  ·  " + t.hand(), x + w / 2, my + chh + 5, 0xFFFFFFFF);

		// the middle: what happened
		String line = switch (t.state()) {
			case NONE -> t.busy() ? "Dealing..." : "Ante up and deal";
			case DECIDING -> "Play (another " + t.ante() + ") or fold?";
			case DONE -> switch (t.outcome()) {
				case "fold" -> "You folded";
				case "noqualify" -> "Dealer doesn't qualify: Ante pays, Play pushes";
				case "win" -> "You beat the dealer!";
				case "push" -> "A tie: your bets come back";
				default -> "The dealer wins";
			};
		};
		int midY = (dy + chh + my) / 2 - 4;
		int net = t.payout() - t.staked();
		int color = !done ? FELT_TEXT : net > 0 ? 0xFFFFD770 : net < 0 ? 0xFFFF8A8A : FELT_TEXT;
		Theme.textCentered(g, font, Theme.fit(font, line, w - 8), x + w / 2, midY - (done ? 5 : 0), color);
		if (done) {
			String sum = (net >= 0 ? "+" : "") + net + " chips";
			Theme.textCentered(g, font, sum, x + w / 2, midY + 6, color);
		}
	}

	// ----- the side panel -----

	private void drawSide(Gfx g, int x, int y, int w, int bottom) {
		Trio t = trio();
		int chips = preview ? 1000 : wallet().chips();
		y += chipsHeader(g, x, y, chips);
		boolean busy = t.busy();
		if (t.state() == Trio.State.DECIDING) {
			Theme.text(g, font, "ANTE " + t.ante() + (t.pair() > 0 ? "  ·  PAIR PLUS " + t.pair() : ""), x, y, Theme.TEXT_FAINT);
			y += 13;
			button(g, "play", "Play  ·  " + t.ante(), x, y, w, 22, UiScreen.Style.SUCCESS, !busy && chips >= t.ante(), () -> t.act(true));
			y += 26;
			button(g, "fold", "Fold", x, y, w, 18, UiScreen.Style.DANGER, !busy, () -> t.act(false));
			y += 26;
			Theme.text(g, font, Theme.fit(font, "Dealer needs Queen high", w), x, y, Theme.TEXT_FAINT);
		} else {
			int pair = PAIR_OPTIONS[pairIdx];
			int maxAnte = Math.max(0, (chips - pair) / 2);
			pendingAnte = Math.max(0, Math.min(pendingAnte, maxAnte));
			y += betRow(g, "trio", "ANTE", x, y, w, pendingAnte, maxAnte, !busy, v -> pendingAnte = v);
			Theme.text(g, font, "PAIR PLUS", x, y, Theme.TEXT_FAINT);
			y += 11;
			int n = PAIR_OPTIONS.length, h = 15, seg = (w - 4) / n;
			Theme.beginBatch();
			Theme.card(g, x, y, w, h, h / 2, Theme.SURFACE, Theme.SURFACE_EDGE);
			for (int i = 0; i < n; i++) {
				int sx = x + 2 + i * seg;
				float hv = hoverAnim("pp" + i, isHovered(sx, y, seg, h));
				if (i == pairIdx) Theme.roundRect(g, sx, y + 2, seg, h - 4, (h - 4) / 2, Theme.lerp(ACCENT, 0xFF000000, 0.35f));
				else if (hv > 0.01f) Theme.roundRect(g, sx, y + 2, seg, h - 4, (h - 4) / 2, Theme.alpha(Theme.SURFACE_HOVER, hv));
			}
			Theme.endBatch(g);
			for (int i = 0; i < n; i++) {
				int sx = x + 2 + i * seg;
				Theme.textCentered(g, font, i == 0 ? "Off" : String.valueOf(PAIR_OPTIONS[i]), sx + seg / 2, y + (h - 8) / 2, i == pairIdx ? Theme.ON_ACCENT : Theme.TEXT_DIM);
				final int idx = i;
				clickable(sx, y, seg, h, () -> pairIdx = idx);
			}
			y += h + 8;
			boolean ok = pendingAnte >= 10 && pendingAnte * 2 + pair <= chips && !busy;
			String label = pendingAnte < 10 ? "Min ante 10" : pendingAnte * 2 + pair > chips ? "Need " + (pendingAnte * 2 + pair) + " chips" : "Deal  ·  " + (pendingAnte + pair);
			button(g, "deal", label, x, y, w, 22, UiScreen.Style.SUCCESS, ok, this::deal);
			y += 28;
			if (t.state() == Trio.State.DONE && (t.bonus() > 0 || t.pairWin() > 0)) {
				String extra = (t.bonus() > 0 ? "Ante bonus " + t.bonus() : "") + (t.bonus() > 0 && t.pairWin() > 0 ? "  ·  " : "")
						+ (t.pairWin() > 0 ? "Pair Plus " + t.pairWin() : "");
				Theme.text(g, font, Theme.fit(font, extra, w), x, y, 0xFFFFD770);
				y += 11;
			}
		}
		// the pay table
		y += 2;
		if (y + 11 * 3 <= bottom - 12) {
			Theme.text(g, font, "PAIR PLUS  ·  ANTE BONUS", x, y, Theme.TEXT_FAINT);
			y += 10;
			for (int i = Trio.HANDS.length - 1; i >= 1 && y + 9 <= bottom - 12; i--) {
				Theme.text(g, font, Theme.fit(font, Trio.HANDS[i], w - 50), x, y, Theme.TEXT_DIM);
				String pays = Trio.PAIR_PLUS[i] + "  ·  " + (Trio.ANTE_BONUS[i] > 0 ? String.valueOf(Trio.ANTE_BONUS[i]) : "-");
				Theme.text(g, font, pays, x + w - font.width(pays), y, Theme.TEXT_FAINT);
				y += 9;
			}
		}
		String err = MinigamesClient.state().recentError();
		if (!err.isEmpty()) Theme.text(g, font, Theme.fit(font, err, w), x, bottom - 10, Theme.RED);
	}

	private void deal() {
		int chips = wallet().chips();
		int pair = PAIR_OPTIONS[pairIdx];
		if (pendingAnte >= 10 && pendingAnte * 2 + pair <= chips) {
			trio().clear();
			trio().deal(pendingAnte, pair);
		}
	}

	@Override
	public boolean keyPressed(KeyEvent event) {
		if (editingAmount()) return super.keyPressed(event);
		Trio t = trio();
		int k = event.key();
		if (t.state() == Trio.State.DECIDING) {
			if (k == InputConstants.KEY_P) {
				t.act(true);
				return true;
			}
			if (k == InputConstants.KEY_F) {
				t.act(false);
				return true;
			}
		} else if (k == InputConstants.KEY_SPACE) {
			deal();
			return true;
		}
		return super.keyPressed(event);
	}

	/** The menu tile's icon: three fanned cards. */
	public static void drawIcon(Gfx g, int cx, int cy, int size) {
		int w = Math.max(4, size * 7 / 20), h = Math.max(6, size * 11 / 20);
		Theme.beginBatch();
		for (int i = 0; i < 3; i++) {
			int x = cx - w / 2 + (i - 1) * (w * 2 / 3), y = cy - h / 2 + (i == 1 ? -1 : 1);
			Theme.card(g, x, y, w, h, 1, 0xFFF7F6F1, 0xFFB9BEC8);
			g.fill(x + w / 2 - 1, y + h / 2 - 1, x + w / 2 + 1, y + h / 2 + 1, i == 1 ? 0xFF1E2128 : 0xFFD63B45);
		}
		Theme.endBatch(g);
	}
}
