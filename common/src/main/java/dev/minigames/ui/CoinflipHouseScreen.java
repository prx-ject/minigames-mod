package dev.minigames.ui;

import java.util.List;

import com.mojang.blaze3d.platform.InputConstants;

import dev.minigames.ChipWallet;
import dev.minigames.Coinflip;
import dev.minigames.MinigamesClient;
import dev.minigames.game.CoinflipSession;
import dev.minigames.mc.Gfx;
import dev.minigames.mc.KeyEvent;
import dev.minigames.net.RelayConnection;
import net.minecraft.sounds.SoundEvents;

/**
 * Coinflip against the house: pick a bet, call heads or tails, and the relay tosses the coin (see
 * {@link Coinflip}). A correct call pays 2.04x. H and T call from the keyboard too.
 */
public final class CoinflipHouseScreen extends UiScreen {
	private static final int[] CHIP_VALUES = {10, 50, 100, 500};
	private static final int[] CHIP_COLORS = {0xFFE0525C, 0xFF3C8DDE, 0xFF2B2F38, 0xFF8E5CE0};

	/** CI screenshot check only: draw without the relay, with 1000 chips. */
	public static boolean preview;

	private static int pendingBet = 50;
	private int px, py, pw, ph;
	private int heardSeq = -1;

	public CoinflipHouseScreen() {
		super("Coinflip");
		bind(com.mojang.blaze3d.platform.InputConstants.KEY_H, "H", "heads");
		bind(com.mojang.blaze3d.platform.InputConstants.KEY_T, "T", "tails");
		bind(com.mojang.blaze3d.platform.InputConstants.KEY_X, "X", "clear");
	}

	private static Coinflip coinflip() {
		return MinigamesClient.state().coinflip();
	}

	private static ChipWallet wallet() {
		return MinigamesClient.state().wallet();
	}

	@Override
	protected void drawContents(Gfx g) {
		pw = Math.min(420, width - 20);
		ph = Math.min(250, height - 20);
		px = (width - pw) / 2;
		py = (height - ph) / 2;
		panel(px, py, pw, ph);
		Theme.panel(g, px, py, pw, ph, 12);

		Theme.textScaled(g, font, "Coinflip", px + 16, py + 14, 1.35f, Theme.TEXT);
		Theme.text(g, font, "Casino  ·  pays 2.04x", px + 16 + Math.round(font.width("Coinflip") * 1.35f) + 10, py + 17, Theme.TEXT_FAINT);
		button(g, "back", "Back", px + pw - 16 - 50, py + 12, 50, 16, UiScreen.Style.SECONDARY, true,
				() -> dev.minigames.mc.Mc.setScreen(new MenuScreen()));
		g.fill(px + 1, py + 34, px + pw - 1, py + 35, Theme.PANEL_EDGE);

		if (!wallet().known() && !preview) {
			boolean offline = MinigamesClient.connection().status() != RelayConnection.Status.ONLINE;
			int cy = py + ph / 2;
			Theme.textCentered(g, font, offline ? "Offline" : "Coinflip needs the updated relay", px + pw / 2, cy - 8, Theme.TEXT);
			Theme.textCentered(g, font, offline ? "Connect to the relay to play with your chips" : "Ask whoever runs the relay to update server.js",
					px + pw / 2, cy + 6, Theme.TEXT_DIM);
			return;
		}

		int side = Math.max(130, Math.min(160, Math.round(pw * 0.38f)));
		int bw = pw - 28 - side - 14;
		drawCoin(g, px + 14, py + 44, bw, ph - 44 - 12);
		drawSide(g, px + pw - 14 - side, py + 46, side, py + ph - 12);
	}

	private void drawCoin(Gfx g, int x, int y, int w, int h) {
		long now = MinigamesClient.now();
		Coinflip c = coinflip();
		Coinflip.Toss t = c.current();
		int r = Math.max(18, Math.min(34, Math.min(w, h) / 5));
		float cx = x + w / 2f, cy = y + h / 2f + 4;
		if (c.waiting()) {
			Coin.drawSpinning(g, font, cx, cy, r, now);
		} else if (t != null) {
			Coin.drawToss(g, font, cx, cy, r, t.face(), now - t.at(), r * 1.8f);
		} else {
			Coin.draw(g, font, cx, cy, r, CoinflipSession.HEADS);
		}
		int ty = Math.round(cy + r + 16);
		if (t != null && t.landed(now) && !c.waiting()) {
			if (heardSeq != t.seq()) {
				heardSeq = t.seq();
				if (t.won()) dev.minigames.Sounds.game(SoundEvents.EXPERIENCE_ORB_PICKUP, 1.2f, 0.5f);
				else dev.minigames.Sounds.game(SoundEvents.UI_BUTTON_CLICK.value(), 0.8f, 0.3f);
			}
			String face = CoinflipSession.SIDES[t.face()];
			String text = t.won() ? face + "! You win " + t.payout() : face + ". You lose " + t.bet();
			Theme.textCentered(g, font, Theme.fit(font, text, w - 8), Math.round(cx), ty, t.won() ? Theme.GREEN : Theme.RED);
		} else if (t == null && !c.waiting()) {
			Theme.textCentered(g, font, "Call heads or tails", Math.round(cx), ty, Theme.TEXT_DIM);
		}

		// the last few results, newest on the right
		List<Coinflip.Toss> recent = c.recent();
		int n = Math.min(recent.size(), Math.max(1, (w - 8) / 15));
		Theme.beginBatch();
		for (int i = 0; i < n; i++) {
			Coinflip.Toss old = recent.get(recent.size() - 1 - i);
			int dx = Math.round(cx) + (n - 1) * 15 / 2 - i * 15;
			Theme.dot(g, dx, y + h - 8, 6, old.won() ? Theme.GREEN : Theme.lerp(Theme.SURFACE_EDGE, Theme.RED, 0.6f));
		}
		Theme.endBatch(g);
		for (int i = 0; i < n; i++) {
			Coinflip.Toss old = recent.get(recent.size() - 1 - i);
			int dx = Math.round(cx) + (n - 1) * 15 / 2 - i * 15;
			Theme.textCentered(g, font, old.face() == CoinflipSession.HEADS ? "H" : "T", dx + 1, y + h - 12, 0xFF15171C);
		}
	}

	private void drawSide(Gfx g, int x, int y, int w, int bottom) {
		Coinflip c = coinflip();
		int chips = preview ? 1000 : wallet().chips();
		int shown = Math.max(0, chips - c.spinningPayout());
		y += chipsHeader(g, x, y, shown);

		pendingBet = Math.max(0, Math.min(pendingBet, chips));
		Theme.text(g, font, "BET", x, y, Theme.TEXT_FAINT);
		int fw = Math.max(44, font.width(String.valueOf(pendingBet)) + 12);
		amountField(g, "bet", x + w - fw, y - 2, fw, 12, pendingBet, Math.min(shown, MAX_TABLE_BET), true, v -> pendingBet = v);
		int all = Math.min(shown, MAX_TABLE_BET);
		allInPill(g, "coinflip", x + font.width("BET") + 6, y, all >= 10 && c.canFlip(), () -> pendingBet = all);
		y += 11;
		int r = 9, gap = Math.max(3, (w - 44 - CHIP_VALUES.length * r * 2) / CHIP_VALUES.length);
		Theme.beginBatch();
		for (int i = 0; i < CHIP_VALUES.length; i++) {
			int ccx = x + r + i * (r * 2 + gap), ccy = y + r;
			boolean can = pendingBet + CHIP_VALUES[i] <= chips;
			float hv = hoverAnim("chip" + i, can && isHovered(ccx - r, ccy - r, r * 2, r * 2));
			int col = can ? CHIP_COLORS[i] : Theme.lerp(CHIP_COLORS[i], Theme.PANEL, 0.7f);
			int lift = Math.round(hv * 2);
			Theme.dot(g, ccx, ccy - lift, r, Theme.lerp(col, 0xFFFFFFFF, 0.6f));
			Theme.dot(g, ccx, ccy - lift, r - 2, col);
		}
		Theme.endBatch(g);
		for (int i = 0; i < CHIP_VALUES.length; i++) {
			int ccx = x + r + i * (r * 2 + gap), ccy = y + r;
			boolean can = pendingBet + CHIP_VALUES[i] <= chips;
			Theme.textCentered(g, font, String.valueOf(CHIP_VALUES[i]), ccx + 1, ccy - 4, can ? 0xFFFFFFFF : Theme.TEXT_FAINT);
			final int add = CHIP_VALUES[i];
			if (can) clickable(ccx - r, ccy - r, r * 2, r * 2, () -> pendingBet += add);
		}
		button(g, "clear", "Clear", x + w - 40, y + 1, 40, 16, UiScreen.Style.GHOST, pendingBet > 0, () -> pendingBet = 0);
		y += r * 2 + 10;

		String win = pendingBet >= 10 ? "Win " + (pendingBet * Coinflip.PAYOUT_HUNDREDTHS / 100) : "Min bet 10";
		Theme.text(g, font, win, x, y, Theme.TEXT_DIM);
		y += 14;
		boolean ok = canFlip(chips);
		int hw = (w - 4) / 2;
		button(g, "heads", "Heads", x, y, hw, 22, UiScreen.Style.PRIMARY, ok, () -> flip(CoinflipSession.HEADS));
		button(g, "tails", "Tails", x + hw + 4, y, w - hw - 4, 22, UiScreen.Style.SECONDARY, ok, () -> flip(CoinflipSession.TAILS));
		y += 30;
		Theme.text(g, font, Theme.fit(font, "Flip a friend: Play tab, Coinflip", w), x, y, Theme.TEXT_FAINT);

		String err = MinigamesClient.state().recentError();
		if (!err.isEmpty()) Theme.text(g, font, Theme.fit(font, err, w), x, bottom - 10, Theme.RED);
	}

	private boolean canFlip(int chips) {
		return pendingBet >= 10 && pendingBet <= chips && coinflip().canFlip();
	}

	/** The side picked last: Space flips it again. */
	private static int lastSide = CoinflipSession.HEADS;

	private void flip(int side) {
		int chips = wallet().chips();
		lastSide = side;
		if (canFlip(chips)) coinflip().flip(pendingBet, side);
	}

	@Override
	public boolean keyPressed(KeyEvent event) {
		if (editingAmount()) return super.keyPressed(event);
		// H and T press their buttons (bound in the constructor); Space flips the last side again
		if (event.key() == InputConstants.KEY_SPACE && !(getFocused() instanceof net.minecraft.client.gui.components.EditBox)) {
			flip(lastSide);
			return true;
		}
		return super.keyPressed(event);
	}
}
