package dev.minigames.ui;

import dev.minigames.MinigamesClient;
import dev.minigames.game.CoinflipSession;
import dev.minigames.mc.Gfx;

/** Coinflip against a friend: one player calls, the coin spins, the winner takes the match (and any wager). */
public final class CoinflipScreen extends GameScreenBase {
	public static final int ACCENT = 0xFFFFC94A;

	private final CoinflipSession game;
	private int px, py, pw, ph;
	private long spinSince;

	public CoinflipScreen(CoinflipSession session) {
		super(session);
		this.game = session;
	}

	@Override
	protected void init() {
		pw = Math.min(330, width - 24);
		ph = Math.min(260, height - 24);
		px = (width - pw) / 2;
		py = (height - ph) / 2;
	}

	@Override
	protected boolean holdOpen() {
		CoinflipSession.Flip f = game.lastFlip();
		return game.flipping() || f != null && MinigamesClient.now() - f.at() < CoinflipSession.FLIP_MS;
	}

	@Override
	protected void drawContents(Gfx g) {
		long now = MinigamesClient.now();
		panel(px, py, pw, ph);
		Theme.panel(g, px, py, pw, ph, 14);
		header(g, "Coinflip", px, py, pw);

		// players, with the side each has once the call is made
		int y = py + 40;
		int chipW = (pw - 32 - 60) / 2;
		int leftX = px + 16, rightX = px + pw - 16 - chipW;
		int call = game.call();
		int mySide = call < 0 ? -1 : game.iCall() ? call : 1 - call;
		drawChip(g, leftX, y, chipW, you(), mySide, game.iCall());
		drawChip(g, rightX, y, chipW, game.opponent(), mySide < 0 ? -1 : 1 - mySide, !game.iCall());
		Theme.textCentered(g, font, "Wins", px + pw / 2, y + 3, Theme.TEXT_FAINT);
		Theme.textCentered(g, font, game.myWins() + " - " + game.theirWins(), px + pw / 2, y + 13, Theme.TEXT_DIM);

		// the coin
		int r = Math.max(16, Math.min(30, (ph - 150) / 3));
		float cx = px + pw / 2f, cy = py + 40 + 30 + 20 + r + 18;
		CoinflipSession.Flip f = game.lastFlip();
		boolean landed = f != null && game.isMatchOver() && now - f.at() >= CoinflipSession.FLIP_MS;
		Theme.beginBatch();
		Theme.dot(g, Math.round(cx), Math.round(cy + r + 6), Math.max(3, r * 2 / 3), Theme.alpha(0xFF000000, 0.25f));
		Theme.endBatch(g);
		if (f != null && game.isMatchOver()) {
			Coin.drawToss(g, font, cx, cy, r, f.face(), now - f.at(), r * 1.6f);
		} else if (game.flipping()) {
			if (spinSince == 0) spinSince = now;
			Coin.drawSpinning(g, font, cx, cy, r, now - spinSince);
		} else {
			spinSince = 0;
			Coin.draw(g, font, cx, cy, r, CoinflipSession.HEADS);
		}

		// under the coin: the call buttons, what's going on, or the result
		int by = py + ph - 32;
		int midX = px + pw / 2;
		int ty = Math.round(cy + r + 16);
		String dots = ".".repeat((int) ((now / 400) % 4));
		if (session.isEnded()) {
			Theme.textCentered(g, font, Theme.fit(font, session.endReason(), pw - 24), midX, by - 16, Theme.RED);
			backToMenuButton(g, midX, by);
			return;
		}
		if (landed) {
			String face = CoinflipSession.SIDES[f.face()];
			Theme.textCentered(g, font, "It landed on " + face, midX, ty, Theme.TEXT_DIM);
			String text = f.iWon() ? (spectating() ? you() + " wins the flip" : "You win the flip!") : game.opponent() + " wins the flip";
			statusText(g, text, f.iWon() ? Theme.GREEN : Theme.RED, true, f.at() + CoinflipSession.FLIP_MS, midX, by - 18, pw - 24);
			rematchButton(g, midX, by, pw - 40, game.iWantRematch(), game.theyWantRematch(), game::requestRematch, false);
			if (game.theyWantRematch() && !game.iWantRematch() && !spectating()) {
				Theme.textCentered(g, font, game.opponent() + " wants a rematch", midX, ty + 12, Theme.TEXT_DIM);
			}
			return;
		}
		if (game.isMatchOver() || game.flipping()) {
			String who = game.iCall() ? you() : game.opponent();
			String side = call >= 0 ? CoinflipSession.SIDES[call] : "";
			Theme.textCentered(g, font, Theme.fit(font, (spectating() || !game.iCall() ? who + " called " : "You called ") + side, pw - 24), midX, ty, Theme.TEXT);
			Theme.textCentered(g, font, "Flipping" + dots, midX, ty + 12, Theme.TEXT_FAINT);
			return;
		}
		if (game.canCall()) {
			Theme.textCentered(g, font, "Call it", midX, ty, Theme.TEXT);
			int bw = Math.min(100, (pw - 48) / 2);
			button(g, "heads", "Heads", midX - bw - 4, by - 4, bw, 22, UiScreen.Style.PRIMARY, true, () -> game.callSide(CoinflipSession.HEADS));
			button(g, "tails", "Tails", midX + 4, by - 4, bw, 22, UiScreen.Style.SECONDARY, true, () -> game.callSide(CoinflipSession.TAILS));
			return;
		}
		String caller = game.iCall() ? you() : game.opponent();
		Theme.textCentered(g, font, Theme.fit(font, caller + " is calling heads or tails" + dots, pw - 24), midX, ty, Theme.TEXT_DIM);
		Theme.textCentered(g, font, "Callers take turns each match", midX, ty + 12, Theme.TEXT_FAINT);
	}

	private void drawChip(Gfx g, int x, int y, int w, String name, int side, boolean caller) {
		Theme.card(g, x, y, w, 30, 10, Theme.SURFACE, caller ? Theme.lerp(Theme.SURFACE_EDGE, ACCENT, 0.6f) : Theme.SURFACE_EDGE);
		Theme.text(g, font, Theme.fit(font, name, w - 16), x + 8, y + 5, Theme.TEXT);
		String sub = side < 0 ? (caller ? "Calls this flip" : "") : CoinflipSession.SIDES[side];
		Theme.text(g, font, Theme.fit(font, sub, w - 16), x + 8, y + 17, side < 0 ? Theme.TEXT_FAINT : side == CoinflipSession.HEADS ? ACCENT : 0xFFDCE2EC);
	}

	/** The menu tile's icon. */
	public static void drawIcon(Gfx g, net.minecraft.client.gui.Font font, int cx, int cy, int size) {
		Coin.drawIcon(g, font, cx, cy, size);
	}
}
