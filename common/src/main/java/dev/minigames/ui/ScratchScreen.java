package dev.minigames.ui;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.platform.NativeImage;

import dev.minigames.ChipWallet;
import dev.minigames.MinigamesClient;
import dev.minigames.Scratch;
import dev.minigames.Scratch.Ticket;
import dev.minigames.Sounds;
import dev.minigames.mc.Gfx;
import dev.minigames.mc.KeyEvent;
import dev.minigames.mc.MouseButtonEvent;
import dev.minigames.mc.Tex;
import dev.minigames.net.RelayConnection;
import net.minecraft.sounds.SoundEvents;

/**
 * Scratch-offs: buy a ticket, then drag the mouse over the silver foil to uncover nine symbols. Three of a
 * kind wins that symbol's prize. The relay prints the ticket and pays out at once (see {@link Scratch});
 * the shown balance waits until the whole card is uncovered. The foil is one small texture that is
 * updated as it's scratched, so it costs one GUI element however much is scratched. Space buys a ticket,
 * or uncovers the rest of the card.
 */
public final class ScratchScreen extends UiScreen {
	public static final int ACCENT = 0xFF4FD1C5;
	private static final String[] PRICE_NAMES = {"10", "50", "250", "Lottery"};
	/** The ticket tab that buys lottery tickets (after the plain prices). */
	private static final int LOTTERY = 3;
	private static final int LOTTO_CARD = 0xFF3B2458, LOTTO_EDGE = 0xFFB68A2E, GOLD = 0xFFFFD770;
	private static final int CARD = 0xFF1C3B44, CARD_EDGE = 0xFF3C7F86;
	private static final int WINDOW = 0xFFF2EEE6, WINDOW_EDGE = 0xFFB9B2A6, WIN_CELL = 0xFFFFE7A3;
	private static final int FOIL_DARK = 0xFF8D939E, FOIL = 0xFFB9BFC9, FOIL_LIGHT = 0xFFDDE2EA;

	/** CI screenshot check only: draw without the relay, with 1000 chips. */
	public static boolean preview;

	private static int priceIdx = 1;
	/** The foil texture, shared by every visit; rebuilt from {@link Scratch} when it changes. */
	private static Tex foilTex;
	private static int foilShown = -1;
	private static Ticket foilTicket;

	private int px, py, pw, ph;
	private int gx, gy, gs;
	private boolean scratching;
	private float lastMx, lastMy;
	private long lastScratchSound;
	private int doneSeq = -1;
	private final boolean[] heardCell = new boolean[9];
	private Ticket heardTicket;

	/** Opens straight on lottery tickets (the Casino tab's Lottery card). */
	public static ScratchScreen lottery() {
		priceIdx = LOTTERY;
		return new ScratchScreen();
	}

	/** Opens on the plain tickets (the Scratch-offs card). */
	public static ScratchScreen plain() {
		if (priceIdx == LOTTERY) priceIdx = 1;
		return new ScratchScreen();
	}

	public ScratchScreen() {
		super("Scratch-offs");
		scratch().requestLottery();
		Ticket t = scratch().ticket();
		if (t != null && scratch().done()) doneSeq = t.seq(); // already finished: no sounds on reopening
	}

	private static Scratch scratch() {
		return MinigamesClient.state().scratch();
	}

	private static ChipWallet wallet() {
		return MinigamesClient.state().wallet();
	}

	@Override
	protected void drawContents(Gfx g) {
		pw = Math.min(460, width - 20);
		ph = Math.min(270, height - 20);
		px = (width - pw) / 2;
		py = (height - ph) / 2;
		panel(px, py, pw, ph);
		Theme.panel(g, px, py, pw, ph, 12);

		Theme.textScaled(g, font, "Scratch-offs", px + 16, py + 14, 1.35f, Theme.TEXT);
		Theme.text(g, font, "Casino  ·  match three to win", px + 16 + Math.round(font.width("Scratch-offs") * 1.35f) + 10, py + 17, Theme.TEXT_FAINT);
		button(g, "back", "Back", px + pw - 16 - 50, py + 12, 50, 16, UiScreen.Style.SECONDARY, true,
				() -> dev.minigames.mc.Mc.setScreen(new MenuScreen()));
		g.fill(px + 1, py + 34, px + pw - 1, py + 35, Theme.PANEL_EDGE);

		if (!wallet().known() && !preview) {
			boolean offline = MinigamesClient.connection().status() != RelayConnection.Status.ONLINE;
			int cy = py + ph / 2;
			Theme.textCentered(g, font, offline ? "Offline" : "Scratch-offs need the updated relay", px + pw / 2, cy - 8, Theme.TEXT);
			Theme.textCentered(g, font, offline ? "Connect to the relay to play with your chips" : "Ask whoever runs the relay to update server.js",
					px + pw / 2, cy + 6, Theme.TEXT_DIM);
			return;
		}

		int side = Math.max(130, Math.min(160, Math.round(pw * 0.36f)));
		int availW = pw - 28 - side - 14, availH = ph - 35 - 20;
		drawTicket(g, px + 14, py + 35 + 10, availW, availH);
		drawSide(g, px + pw - 14 - side, py + 46, side, py + ph - 12);
	}

	// ----- the ticket -----

	private void drawTicket(Gfx g, int x, int y, int w, int h) {
		Scratch sc = scratch();
		Ticket t = sc.ticket();
		if (scratching) scratchTo(mouseX, mouseY);
		playSounds(sc, t);

		// the card: a header, the 3x3 window under the foil, and a result line
		gs = Math.max(48, Math.min(w - 16, h - 40));
		gs -= gs % 3;
		int cw = gs + 16, chh = gs + 40;
		int cx = x + (w - cw) / 2, cy = y + (h - chh) / 2;
		gx = cx + 8;
		gy = cy + 20;
		boolean lotto = t != null ? t.lottery() : priceIdx == LOTTERY;
		Theme.bevel(g, cx, cy, cw, chh, 4, lotto ? LOTTO_CARD : CARD, lotto ? LOTTO_EDGE : CARD_EDGE);
		String head = lotto ? (sc.lotteryPot() >= 0 ? "LOTTERY  ·  POT " + sc.lotteryPot() : "LOTTERY") : "MATCH 3 TO WIN";
		Theme.textCentered(g, font, Theme.fit(font, head, cw - 6), cx + cw / 2, cy + 7, lotto ? GOLD : ACCENT);

		boolean done = sc.done();
		int cell = gs / 3;
		Theme.beginBatch();
		Theme.card(g, gx - 1, gy - 1, gs + 2, gs + 2, 2, WINDOW, WINDOW_EDGE);
		if (t != null) {
			for (int c = 0; c < 9; c++) {
				int x0 = gx + (c % 3) * cell, y0 = gy + (c / 3) * cell;
				if (done && t.winning(c)) Theme.roundRect(g, x0 + 2, y0 + 2, cell - 4, cell - 4, 3, WIN_CELL);
				if (c % 3 > 0) g.fill(x0, y0 + 3, x0 + 1, y0 + cell - 3, WINDOW_EDGE);
				if (c / 3 > 0) g.fill(x0 + 3, y0, x0 + cell - 3, y0 + 1, WINDOW_EDGE);
				if (t.lottery()) lottoBadge(g, t.grid()[c], x0 + cell / 2, y0 + cell / 2, cell * 0.8f);
				else SlotsScreen.drawSymbol(g, t.grid()[c], x0 + cell / 2, y0 + cell / 2, cell * 0.72f);
			}
		}
		Theme.endBatch(g);
		if (t != null && t.lottery()) {
			for (int c = 0; c < 9; c++) {
				int x0 = gx + (c % 3) * cell, y0 = gy + (c / 3) * cell;
				String label = lottoLabel(t.grid()[c]);
				float k = Math.min(1f, (cell * 0.7f) / Math.max(1, font.width(label)));
				Theme.textScaled(g, font, label, x0 + cell / 2f - font.width(label) * k / 2f, y0 + cell / 2f - 4 * k, k,
						t.grid()[c] == Scratch.LOTTERY_POT_SYMBOL ? 0xFF3A2A00 : 0xFFFFFFFF);
			}
		}

		// the foil on top, as one texture
		g.nextStratum();
		Tex foil = foil(sc, t);
		if (foil != null) g.blit(foil, gx, gy, gx + gs, gy + gs, 0f, 1f, 0f, 1f);
		g.nextStratum();

		String line;
		int color;
		if (t == null) {
			line = sc.waiting() ? "Printing your ticket..." : sc.noAnswer() ? "No answer from the relay" : "Buy a ticket to start";
			color = Theme.TEXT_DIM;
		} else if (!done) {
			line = "Drag to scratch";
			color = 0xFFB6CDD0;
		} else if (t.grand()) {
			line = "JACKPOT! You won the pot: " + t.payout() + " chips!";
			color = GOLD;
		} else if (t.payout() > 0) {
			line = "You won " + t.payout() + " chips!";
			color = 0xFFFFD770;
		} else {
			line = "No match this time";
			color = 0xFFB6CDD0;
		}
		Theme.textCentered(g, font, Theme.fit(font, line, cw - 8), cx + cw / 2, gy + gs + 7, color);
	}

	private boolean overFoil(double mx, double my) {
		return mx >= gx && my >= gy && mx < gx + gs && my < gy + gs;
	}

	private void scratchTo(float mx, float my) {
		if (gs <= 0) return;
		float k = Scratch.MASK / (float) gs;
		int gone = scratch().scratch((lastMx - gx) * k, (lastMy - gy) * k, (mx - gx) * k, (my - gy) * k, 2.6f);
		lastMx = mx;
		lastMy = my;
		long now = MinigamesClient.now();
		if (gone > 0 && now - lastScratchSound > 90) {
			lastScratchSound = now;
			Sounds.game(SoundEvents.BRUSH_GENERIC, 1.5f + (float) Math.random() * 0.3f, 0.25f);
		}
	}

	/** A pop as each symbol shows, then a sting when the card is done. */
	private void playSounds(Scratch sc, Ticket t) {
		if (t == null) return;
		if (t != heardTicket) {
			heardTicket = t;
			for (int c = 0; c < 9; c++) heardCell[c] = sc.revealed(c);
		}
		int pops = 0;
		for (int c = 0; c < 9; c++) {
			if (sc.revealed(c) && !heardCell[c]) {
				heardCell[c] = true;
				pops++;
			}
		}
		if (sc.done() && doneSeq != t.seq()) {
			doneSeq = t.seq();
			if (t.mult() >= 10 || t.grand() || t.lottery() && t.payout() >= 5000) Sounds.sting(1);
			else if (t.payout() > 0) Sounds.game(SoundEvents.EXPERIENCE_ORB_PICKUP, 1.2f, 0.5f);
			else Sounds.game(SoundEvents.UI_BUTTON_CLICK.value(), 0.8f, 0.25f);
		} else if (pops > 0) {
			Sounds.game(SoundEvents.UI_BUTTON_CLICK.value(), 1.7f, 0.2f);
		}
	}

	/** The foil texture, brought up to date with what's been scratched. */
	private static Tex foil(Scratch sc, Ticket t) {
		try {
			if (foilTex == null) {
				NativeImage img = new NativeImage(Scratch.MASK, Scratch.MASK, true);
				foilTex = Tex.of("minigames scratch foil", img);
				foilShown = -1;
			}
			if (foilShown != sc.foilVersion() || foilTicket != t) {
				for (int y = 0; y < Scratch.MASK; y++) {
					for (int x = 0; x < Scratch.MASK; x++) {
						boolean gone = t != null && sc.scratched(x, y);
						foilTex.setPixel(x, y, gone ? 0 : foilColor(x, y));
					}
				}
				foilTex.upload();
				foilShown = sc.foilVersion();
				foilTicket = t;
			}
			return foilTex;
		} catch (RuntimeException e) {
			return null;
		}
	}

	/** Brushed silver with a faint diagonal sheen, a sparkle here and there, and seams between the cells. */
	private static int foilColor(int x, int y) {
		int cx = x % Scratch.CELL, cy = y % Scratch.CELL;
		if (cx == 0 || cy == 0 || cx == Scratch.CELL - 1 || cy == Scratch.CELL - 1) return FOIL_DARK;
		int h = (x * 73856093) ^ (y * 19349663);
		h ^= h >>> 13;
		float n = ((h & 0xFF) / 255f - 0.5f) * 0.22f;
		float sheen = (float) Math.sin((x + y) * 0.21f) * 0.18f;
		int c = Theme.lerp(FOIL, n + sheen > 0 ? FOIL_LIGHT : FOIL_DARK, Math.abs(n + sheen));
		if ((h & 0x3F) == 0) c = 0xFFF6F8FC;
		// a "?" stamped in the middle of each cell
		int qx = cx - Scratch.CELL / 2 + 2, qy = cy - Scratch.CELL / 2 + 3;
		if (qmark(qx, qy)) c = Theme.lerp(c, FOIL_DARK, 0.6f);
		return c;
	}

	private static final String[] QMARK = {".###.", "#...#", "....#", "..##.", "..#..", ".....", "..#.."};

	private static boolean qmark(int x, int y) {
		return y >= 0 && y < QMARK.length && x >= 0 && x < 5 && QMARK[y].charAt(x) == '#';
	}

	// ----- the side panel -----

	private void drawSide(Gfx g, int x, int y, int w, int bottom) {
		Scratch sc = scratch();
		int chips = preview ? 1000 : wallet().chips();
		int shown = Math.max(0, chips - sc.hiddenPayout());
		Theme.text(g, font, "YOUR CHIPS", x, y, Theme.TEXT_FAINT);
		Theme.textScaled(g, font, String.valueOf(shown), x, y + 11, 1.5f, Theme.AMBER);
		y += 32;

		boolean inPlay = sc.inPlay();
		Theme.text(g, font, "TICKET", x, y, Theme.TEXT_FAINT);
		y += 11;
		int n = Scratch.PRICES.length, h = 16;
		int seg = (w - 4) / n;
		Theme.beginBatch();
		Theme.card(g, x, y, w, h, h / 2, Theme.SURFACE, Theme.SURFACE_EDGE);
		for (int i = 0; i < n; i++) {
			int sx = x + 2 + i * seg;
			float hv = hoverAnim("price" + i, !inPlay && isHovered(sx, y, seg, h));
			if (i == priceIdx) Theme.roundRect(g, sx, y + 2, seg, h - 4, (h - 4) / 2, Theme.lerp(ACCENT, 0xFF000000, inPlay ? 0.6f : 0.35f));
			else if (hv > 0.01f) Theme.roundRect(g, sx, y + 2, seg, h - 4, (h - 4) / 2, Theme.alpha(Theme.SURFACE_HOVER, hv));
		}
		Theme.endBatch(g);
		for (int i = 0; i < n; i++) {
			int sx = x + 2 + i * seg;
			Theme.textCentered(g, font, PRICE_NAMES[i], sx + seg / 2, y + (h - 8) / 2, i == priceIdx ? Theme.ON_ACCENT : Theme.TEXT_DIM);
			final int idx = i;
			if (!inPlay) clickable(sx, y, seg, h, () -> {
				priceIdx = idx;
				if (idx == LOTTERY) scratch().requestLottery();
			});
		}
		y += h + 8;

		boolean lotto = priceIdx == LOTTERY;
		int price = lotto ? sc.lotteryPrice() : Scratch.PRICES[priceIdx];
		if (inPlay) {
			button(g, "reveal", "Reveal all", x, y, w, 22, UiScreen.Style.SECONDARY, true, sc::revealAll);
		} else {
			boolean ok = canBuy(chips);
			String label = sc.waiting() ? "Printing..." : "Buy ticket  ·  " + price;
			if (lotto && !sc.waiting()) {
				if (sc.lotteryLeft() == 0) label = "No tickets left today";
				else if (chips - price < sc.lotteryKeep()) label = "Need " + (price + sc.lotteryKeep()) + " chips";
			}
			button(g, "buy", label, x, y, w, 22, UiScreen.Style.SUCCESS, ok, this::buy);
		}
		y += 32;
		if (lotto) {
			drawLotteryPrizes(g, sc, x, y, w, bottom);
			String err = MinigamesClient.state().recentError();
			if (err.isEmpty() && sc.noAnswer()) err = "The relay needs the new server.js";
			if (!err.isEmpty()) Theme.text(g, font, Theme.fit(font, err, w), x, bottom - 10, Theme.RED);
			return;
		}

		// the prizes: three of a symbol pays this many times the ticket
		Theme.text(g, font, "THREE OF A KIND PAYS", x, y, Theme.TEXT_FAINT);
		y += 12;
		int rowH = Math.max(12, Math.min(16, (bottom - 14 - y) / 3));
		int colW = w / 2;
		Theme.beginBatch();
		for (int i = 0; i < Scratch.MULTS.length; i++) {
			int ix = x + (i / 3) * colW + rowH / 2, iy = y + (i % 3) * rowH + rowH / 2;
			SlotsScreen.drawSymbol(g, i, ix, iy, rowH * 0.95f);
		}
		Theme.endBatch(g);
		Ticket t = sc.ticket();
		for (int i = 0; i < Scratch.MULTS.length; i++) {
			int tx = x + (i / 3) * colW + rowH + 4, ty = y + (i % 3) * rowH + (rowH - 8) / 2;
			boolean hit = t != null && sc.done() && t.win() == i;
			String label = Scratch.MULTS[i] + "x";
			String value = "= " + price * Scratch.MULTS[i];
			Theme.text(g, font, label, tx, ty, hit ? 0xFFFFD770 : Theme.TEXT);
			if (font.width(label) + 4 + font.width(value) <= colW - rowH - 6) Theme.text(g, font, value, tx + font.width(label) + 4, ty, Theme.TEXT_FAINT);
		}

		String err = MinigamesClient.state().recentError();
		if (err.isEmpty() && sc.noAnswer()) err = "The relay needs the new server.js";
		if (!err.isEmpty()) Theme.text(g, font, Theme.fit(font, err, w), x, bottom - 10, Theme.RED);
	}

	private boolean canBuy(int chips) {
		Scratch sc = scratch();
		if (priceIdx == LOTTERY) return sc.lotteryLeft() != 0 && chips - sc.lotteryPrice() >= sc.lotteryKeep() && sc.canBuy();
		return Scratch.PRICES[priceIdx] <= chips && sc.canBuy();
	}

	private void buy() {
		if (!canBuy(wallet().chips())) return;
		if (priceIdx == LOTTERY) scratch().buyLottery();
		else scratch().buy(Scratch.PRICES[priceIdx]);
	}

	/** The lottery prizes, the pot and how many tickets are left today. */
	private void drawLotteryPrizes(Gfx g, Scratch sc, int x, int y, int w, int bottom) {
		Theme.text(g, font, "THREE OF A KIND WINS", x, y, Theme.TEXT_FAINT);
		y += 12;
		int rows = 4, rowH = Math.max(10, Math.min(13, (bottom - 26 - y) / rows)), colW = w / 2;
		for (int i = 0; i <= Scratch.LOTTERY_PRIZES.length; i++) {
			int col = i / rows, row = i % rows;
			int tx = x + col * colW, ty = y + row * rowH;
			boolean pot = i == Scratch.LOTTERY_PRIZES.length;
			String label = pot ? "POT " + Math.max(0, sc.lotteryPot()) : String.valueOf(Scratch.LOTTERY_PRIZES[i]);
			Ticket t = sc.ticket();
			boolean hit = t != null && t.lottery() && sc.done() && t.win() == (pot ? Scratch.LOTTERY_POT_SYMBOL : i);
			Theme.text(g, font, Theme.fit(font, label, colW - 4), tx, ty, hit ? GOLD : pot ? GOLD : Theme.TEXT);
		}
		y += rows * rowH + 4;
		String left = sc.lotteryLeft() < 0 ? "" : sc.lotteryLeft() + " of " + sc.lotteryDaily() + " tickets left today";
		Theme.text(g, font, Theme.fit(font, left, w), x, y, Theme.TEXT_FAINT);
		Theme.text(g, font, Theme.fit(font, "Pot: 1 in " + String.format("%,d", sc.lotteryOdds()) + "  ·  keep " + sc.lotteryKeep(), w), x, y + 10, Theme.TEXT_FAINT);
	}

	private static String lottoLabel(int symbol) {
		if (symbol >= Scratch.LOTTERY_PRIZES.length) return "POT";
		return WheelScreen.prizeLabel(Scratch.LOTTERY_PRIZES[symbol]);
	}

	/** A round badge behind a lottery prize: cooler for small prizes, gold for the pot. */
	private static void lottoBadge(Gfx g, int symbol, int cx, int cy, float size) {
		int[] cols = {0xFF4A5A7A, 0xFF3C8DDE, 0xFF2BB673, 0xFF9B5CF6, 0xFFFF8A3D, 0xFFE5484D, 0xFFFFC83D};
		int r = Math.max(4, Math.round(size / 2));
		int c = cols[Math.max(0, Math.min(cols.length - 1, symbol))];
		Theme.dot(g, cx, cy, r, Theme.lerp(c, 0xFF000000, 0.35f));
		Theme.dot(g, cx, cy, r - 2, c);
	}

	// ----- input -----

	@Override
	public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
		if (super.mouseClicked(event, doubleClick)) return true;
		if (event.button() == InputConstants.MOUSE_BUTTON_LEFT && scratch().inPlay() && overFoil(mouseX, mouseY)) {
			scratching = true;
			lastMx = mouseX;
			lastMy = mouseY;
			scratchTo(mouseX, mouseY);
			return true;
		}
		return false;
	}

	@Override
	public boolean mouseReleased(MouseButtonEvent event) {
		scratching = false;
		return super.mouseReleased(event);
	}

	@Override
	public boolean keyPressed(KeyEvent event) {
		if (editingAmount()) return super.keyPressed(event);
		if (event.key() == InputConstants.KEY_SPACE) {
			if (scratch().inPlay()) scratch().revealAll();
			else buy();
			return true;
		}
		return super.keyPressed(event);
	}

	/** The Lottery card's icon: a purple and gold ticket with a star. */
	public static void drawLotteryIcon(Gfx g, int cx, int cy, int size) {
		int w = size, h = Math.max(6, Math.round(size * 0.72f));
		int x = cx - w / 2, y = cy - h / 2;
		Theme.beginBatch();
		Theme.card(g, x, y, w, h, 2, LOTTO_CARD, LOTTO_EDGE);
		int pad = Math.max(1, size / 8);
		Theme.roundRect(g, x + w / 2, y + pad, w / 2 - pad, h - pad * 2, 1, FOIL);
		SlotsScreen.drawSymbol(g, 4, x + pad + (w / 2 - pad) / 2, cy, h * 0.6f);
		Theme.endBatch(g);
	}

	/** The menu tile's icon: a ticket with half its foil scratched off. */
	public static void drawIcon(Gfx g, int cx, int cy, int size) {
		int w = size, h = Math.max(6, Math.round(size * 0.72f));
		int x = cx - w / 2, y = cy - h / 2;
		Theme.beginBatch();
		Theme.card(g, x, y, w, h, 2, CARD, CARD_EDGE);
		int pad = Math.max(1, size / 8);
		Theme.roundRect(g, x + pad, y + pad, w - pad * 2, h - pad * 2, 1, WINDOW);
		Theme.roundRect(g, x + w / 2, y + pad, w / 2 - pad, h - pad * 2, 1, FOIL);
		SlotsScreen.drawSymbol(g, 4, x + pad + (w / 2 - pad) / 2, cy, h * 0.6f);
		Theme.endBatch(g);
	}
}
