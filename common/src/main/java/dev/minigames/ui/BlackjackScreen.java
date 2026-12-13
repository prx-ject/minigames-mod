package dev.minigames.ui;

import java.util.List;

import dev.minigames.MinigamesClient;
import dev.minigames.game.BlackjackSession;
import dev.minigames.game.BlackjackSession.Hand;
import dev.minigames.game.BlackjackSession.Phase;
import dev.minigames.game.BlackjackSession.Result;
import dev.minigames.game.BlackjackSession.Seat;
import dev.minigames.mc.Gfx;

/** The Blackjack table: the house at the top, up to four seats along the bottom. */
public final class BlackjackScreen extends GameScreenBase {
	private static final int FELT = 0xFF0C3A33, FELT_EDGE = 0xFF1B5C50, FELT_LINE = 0xFF2A7464, FELT_TEXT = 0xFF7FB8A9;
	private static final int[] CHIP_VALUES = {10, 50, 100, 500};
	private static final int[] CHIP_COLORS = {0xFFE0525C, 0xFF3C8DDE, 0xFF2B2F38, 0xFF8E5CE0};
	private static final int CW = 22, CH = 31;
	private static final long FLY_MS = 260, FLIP_MS = 240;

	private final BlackjackSession game;
	private int px, py, pw, ph, fx, fy, fw, fh;
	private int pendingBet;

	public BlackjackScreen(BlackjackSession session) {
		super(session);
		bind(com.mojang.blaze3d.platform.InputConstants.KEY_SPACE, "Space", "bet", "newtable");
		bind(com.mojang.blaze3d.platform.InputConstants.KEY_H, "H", "hit");
		bind(com.mojang.blaze3d.platform.InputConstants.KEY_S, "S", "stand");
		bind(com.mojang.blaze3d.platform.InputConstants.KEY_D, "D", "double");
		bind(com.mojang.blaze3d.platform.InputConstants.KEY_P, "P", "split");
		bind(com.mojang.blaze3d.platform.InputConstants.KEY_X, "X", "clear");
		this.game = session;
	}

	@Override
	protected void init() {
		pw = Math.min(470, width - 24);
		ph = Math.min(310, height - 24);
		px = (width - pw) / 2;
		py = (height - ph) / 2;
		fx = px + 12;
		fy = py + 36;
		fw = pw - 24;
		fh = ph - 36 - 44;
	}

	@Override
	protected boolean holdOpen() {
		long now = MinigamesClient.now();
		return game.dealt() && now < game.settledAt() && game.settledAt() != Long.MAX_VALUE;
	}

	@Override
	protected void drawContents(Gfx g) {
		long now = MinigamesClient.now();
		panel(px, py, pw, ph);
		List<Seat> seats = game.seats();
		int n = Math.max(1, seats.size());
		int sw = (fw - 16) / n;
		int seatTop = fy + fh - 92;

		// ----- shapes: panel, felt, seat areas, chips, badges -----
		Theme.beginBatch();
		Theme.panel(g, px, py, pw, ph, 14);
		Theme.card(g, fx, fy, fw, fh, 12, FELT, FELT_EDGE);
		// the arc line where the house's rule is printed
		Theme.roundRect(g, fx + 40, fy + 70, fw - 80, 1, 0, FELT_LINE);
		for (int i = 0; i < seats.size(); i++) {
			Seat s = seats.get(i);
			int sx = fx + 8 + i * sw;
			boolean turn = game.turnSeat() == i;
			boolean mine = i == game.meIndex();
			int edge = turn ? Theme.lerp(FELT_EDGE, Theme.AMBER, 0.6f + 0.4f * pulse(now)) : mine ? Theme.lerp(FELT_EDGE, Theme.ACCENT, 0.5f) : FELT_EDGE;
			Theme.card(g, sx + 3, seatTop, sw - 6, 88, 10, s.active() ? 0xFF0F4239 : 0xFF0B2E29, edge);
			int bet = displayedBet(s, i);
			if (bet > 0) chipStack(g, sx + sw / 2 + (sw - 6) / 2 - 22, seatTop + 66, bet);
		}
		badges(g, seats, sw, seatTop, now);
		Theme.endBatch(g);

		// ----- cards -----
		Cards.begin();
		Hand dealer = game.dealer();
		int shoeX = fx + fw - 34, shoeY = fy + 8;
		Cards.card(0, false, shoeX, shoeY, CW, CH, 1f); // the shoe
		if (game.dealt()) {
			int dx = fx + fw / 2 - handWidth(dealer.cards().size(), 14) / 2;
			for (int c = 0; c < dealer.cards().size(); c++) {
				// the hole card stays face down until the dealer plays (spectators see it straight away)
				long flipAt = c == 1 && !spectating() ? game.holeShownAt() : -1;
				drawCard(dealer.cards().get(c), dealer.dealtAt(c), flipAt, dx + c * 14, fy + 22, shoeX, shoeY, now);
			}
			for (int i = 0; i < seats.size(); i++) {
				Seat s = seats.get(i);
				List<Hand> hands = s.hands();
				int sx = fx + 8 + i * sw;
				int area = (sw - 14) / Math.max(1, hands.size());
				for (int h = 0; h < hands.size(); h++) {
					Hand hand = hands.get(h);
					int k = hand.cards().size();
					int step = k <= 1 ? 0 : Math.max(8, Math.min(13, (area - CW) / (k - 1)));
					int hx = sx + 7 + h * area + (area - handWidth(k, step)) / 2;
					for (int c = 0; c < k; c++) {
						drawCard(hand.cards().get(c), hand.dealtAt(c), -1, hx + c * step, seatTop + 20, shoeX, shoeY, now);
					}
				}
			}
		}
		Cards.flush(g, font);

		// ----- text -----
		Theme.textScaled(g, font, "Blackjack", px + 16, py + 14, 1.35f, Theme.TEXT);
		if (!spectating() && game.mySeat() != null) {
			// whether these chips carry over (relay wallet) or are practice chips (offline / older relay)
			String note = game.usesWallet() ? "Chips are saved" : "Practice chips";
			Theme.text(g, font, note, px + 16 + Math.round(font.width("Blackjack") * 1.35f) + 10, py + 17,
					game.usesWallet() ? Theme.AMBER : Theme.TEXT_FAINT);
		}
		String shoe = game.shoeLeft() + " cards in the shoe";
		Theme.text(g, font, shoe, px + pw - 16 - 50 - 10 - font.width(shoe), py + 17, Theme.TEXT_FAINT);
		button(g, "leave", session.isEnded() ? "Close" : "Leave", px + pw - 16 - 50, py + 12, 50, 16, UiScreen.Style.DANGER, true, this::leaveMatch);

		String dl = "Dealer";
		if (game.dealt()) {
			int v = visibleTotal(dealer, now, !spectating() && now < game.holeShownAt());
			if (v > 0) dl += "  " + v;
		}
		Theme.text(g, font, dl, fx + 10, fy + 9, FELT_TEXT);
		Theme.textCentered(g, font, Theme.fit(font, "Dealer hits soft 16 or less, stands on all 17  ·  Blackjack pays 2:1", fw - 30), fx + fw / 2, fy + 74, FELT_TEXT);
		String msg = game.message();
		if (!msg.isEmpty()) Theme.textCentered(g, font, Theme.fit(font, msg, fw - 30), fx + fw / 2, fy + 86, Theme.AMBER);
		if (game.dealt() && game.dealer().result() == Result.BUST && now >= game.settledAt()) {
			Theme.text(g, font, "Bust", fx + fw / 2 + handWidth(dealer.cards().size(), 14) / 2 + 6, fy + 33, Theme.RED);
		}
		for (int i = 0; i < seats.size(); i++) seatText(g, seats.get(i), i, fx + 8 + i * sw, sw, seatTop, now);

		drawControls(g, now);
	}

	// ----- pieces -----

	private static float pulse(long now) {
		return 0.5f + 0.5f * (float) Math.sin(now / 260.0);
	}

	private static int handWidth(int cards, int step) {
		return cards <= 0 ? 0 : CW + (cards - 1) * step;
	}

	/** Chips in front of a seat: the bet on the table, or my bet being made. */
	private int displayedBet(Seat s, int i) {
		if (game.phase() == Phase.BETTING && i == game.meIndex() && !s.hasBet() && betsOpen()) return pendingBet;
		if (game.phase() == Phase.PLAYING || game.phase() == Phase.REVEAL || game.phase() == Phase.BETTING && s.hasBet()) {
			int total = 0;
			if (game.phase() == Phase.PLAYING) {
				for (Hand h : s.hands()) total += h.bet();
			} else {
				total = s.bet();
			}
			return total;
		}
		return 0;
	}

	private void chipStack(Gfx g, int x, int y, int amount) {
		int k = 0;
		for (int d = CHIP_VALUES.length - 1; d >= 0 && k < 9; d--) {
			int count = amount / CHIP_VALUES[d];
			amount -= count * CHIP_VALUES[d];
			for (int c = 0; c < count && k < 9; c++, k++) {
				int cy = y - k * 2;
				Theme.roundRect(g, x, cy + 1, 16, 5, 2, 0xFF061C18);
				Theme.roundRect(g, x, cy, 16, 5, 2, CHIP_COLORS[d]);
				Theme.roundRect(g, x + 6, cy + 1, 4, 3, 1, Theme.lerp(CHIP_COLORS[d], 0xFFFFFFFF, 0.55f));
			}
		}
	}

	private void badges(Gfx g, List<Seat> seats, int sw, int seatTop, long now) {
		for (int i = 0; i < seats.size(); i++) {
			List<Hand> hands = seats.get(i).hands();
			int sx = fx + 8 + i * sw;
			int area = (sw - 14) / Math.max(1, hands.size());
			for (int h = 0; h < hands.size(); h++) {
				String label = badge(hands.get(h), now);
				if (label == null) continue;
				int bw = font.width(label) + 10;
				int bx = sx + 7 + h * area + (area - bw) / 2;
				int color = badgeColor(hands.get(h), now);
				Theme.card(g, bx, seatTop + 5, bw, 12, 6, Theme.lerp(0xFF0F4239, color, 0.22f), color);
			}
		}
	}

	private String badge(Hand h, long now) {
		if (!game.dealt() || h.cards().isEmpty() || h.dealtAt(h.cards().size() - 1) > now) return null;
		boolean settled = now >= game.settledAt();
		if (settled) {
			return switch (h.result()) {
				case BLACKJACK -> "Blackjack!";
				case BUST -> "Bust";
				case WIN -> "Win";
				case PUSH -> "Push";
				case LOSE -> "Lose";
				default -> null;
			};
		}
		if (h.bust()) return "Bust";
		if (h.blackjack()) return "Blackjack!";
		return null;
	}

	private int badgeColor(Hand h, long now) {
		Result r = now >= game.settledAt() ? h.result() : h.bust() ? Result.BUST : Result.BLACKJACK;
		return switch (r) {
			case BLACKJACK -> Theme.AMBER;
			case WIN -> Theme.GREEN;
			case PUSH -> Theme.TEXT_DIM;
			default -> Theme.RED;
		};
	}

	/** A card sliding in from the shoe, turning over as it lands (or later, for the hole card). */
	private void drawCard(int card, long dealtAt, long flipAt, int x, int y, int shoeX, int shoeY, long now) {
		if (now < dealtAt) return;
		float p = Theme.easeOut((now - dealtAt) / (float) FLY_MS);
		float cx = shoeX + (x - shoeX) * p, cy = shoeY + (y - shoeY) * p;
		boolean faceUp;
		float flip;
		if (flipAt < 0) {
			// turns over while flying in
			float f = Theme.clamp((now - dealtAt) / (float) FLY_MS);
			faceUp = f >= 0.5f;
			flip = Math.abs((float) Math.cos(Math.PI * f));
		} else if (now < flipAt) {
			faceUp = false;
			flip = 1f;
		} else {
			float f = Theme.clamp((now - flipAt) / (float) FLIP_MS);
			faceUp = f >= 0.5f;
			flip = Math.abs((float) Math.cos(Math.PI * f));
		}
		Cards.card(card, faceUp, cx, cy, CW, CH, flip);
	}

	private static int visibleTotal(Hand h, long now, boolean holeHidden) {
		java.util.List<Integer> shown = new java.util.ArrayList<>();
		for (int c = 0; c < h.cards().size(); c++) {
			if (h.dealtAt(c) > now) continue;
			if (holeHidden && c == 1) continue;
			shown.add(h.cards().get(c));
		}
		return shown.isEmpty() ? 0 : BlackjackSession.total(shown);
	}

	private void seatText(Gfx g, Seat s, int i, int sx, int sw, int seatTop, long now) {
		boolean mine = i == game.meIndex();
		int inner = sw - 6;
		int x = sx + 3;
		// hand values under the badges
		List<Hand> hands = s.hands();
		int area = (sw - 14) / Math.max(1, hands.size());
		if (game.dealt()) {
			for (int h = 0; h < hands.size(); h++) {
				Hand hand = hands.get(h);
				if (badge(hand, now) != null) {
					String label = badge(hand, now);
					int bw = font.width(label) + 10;
					int bx = sx + 7 + h * area + (area - bw) / 2;
					Theme.text(g, font, label, bx + 5, seatTop + 7, badgeColor(hand, now));
				} else {
					int v = visibleTotal(hand, now, false);
					if (v > 0) {
						String t = (hand.soft() && v < 21 && visibleTotal(hand, now, false) == hand.total() ? "soft " : "") + v;
						if (hands.size() > 1 && game.turnSeat() == i && game.turnHand() == h) t = "> " + t;
						Theme.textCentered(g, font, t, sx + 7 + h * area + area / 2, seatTop + 7, Theme.TEXT);
					}
				}
			}
		}
		String name = mine && !spectating() ? "You" : s.name();
		int nameColor = !s.active() ? Theme.TEXT_FAINT : mine ? 0xFFB9A8FF : Theme.TEXT;
		Theme.text(g, font, Theme.fit(font, name, inner - 12), x + 6, seatTop + 56, nameColor);
		String chips = s.active() ? s.chips() + " chips" : "left";
		if (s.active() && !s.canPlay() && game.phase() == Phase.BETTING && !s.hasBet()) chips = s.chips() + " · sitting out";
		Theme.text(g, font, Theme.fit(font, chips, inner - 34), x + 6, seatTop + 70, Theme.TEXT_DIM);
		int bet = displayedBet(s, i);
		if (game.phase() == Phase.BETTING && s.hasBet() && s.active()) {
			Theme.text(g, font, "Bet in", x + 6, seatTop + 44, Theme.GREEN);
		} else if (game.phase() == Phase.BETTING && !s.hasBet() && s.canPlay() && betsOpen() && !mine) {
			Theme.text(g, font, "Betting...", x + 6, seatTop + 44, FELT_TEXT);
		} else if (game.dealt() && now >= game.settledAt() && game.phase() != Phase.PLAYING && s.lastDelta() != 0) {
			String d = (s.lastDelta() > 0 ? "+" : "") + s.lastDelta();
			Theme.text(g, font, d, x + 6, seatTop + 44, s.lastDelta() > 0 ? Theme.GREEN : Theme.RED);
		}
		if (bet > 0) Theme.text(g, font, String.valueOf(bet), x + inner - 26 - font.width(String.valueOf(bet)), seatTop + 70, Theme.AMBER);
	}

	/** Bets can be made once the last round's results have been shown. */
	private boolean betsOpen() {
		return !game.dealt() || MinigamesClient.now() >= game.settledAt();
	}

	// ----- controls under the table -----

	private void drawControls(Gfx g, long now) {
		int cx = px + pw / 2;
		int by = py + ph - 32;
		Seat me = game.mySeat();
		if (session.isEnded()) {
			Theme.text(g, font, Theme.fit(font, session.endReason(), pw / 2 - 70), px + 16, by + 6, Theme.RED);
			backToMenuButton(g, cx, by);
			return;
		}
		if (spectating() || me == null) {
			Theme.textCentered(g, font, Theme.fit(font, spectatorLine(), pw - 40), cx, by + 6, Theme.TEXT_DIM);
			return;
		}
		switch (game.phase()) {
			case OVER -> {
				Theme.textCentered(g, font, Theme.fit(font, game.statusLine(), pw - 200), cx - 50, by + 6, Theme.AMBER);
				if (game.solo()) button(g, "newtable", "New table", cx + 70, by, 90, 20, UiScreen.Style.PRIMARY, true, game::newTable);
			}
			case BETTING -> {
				if (!betsOpen()) {
					Theme.textCentered(g, font, "Paying out...", cx, by + 6, Theme.TEXT_DIM);
				} else if (!me.canPlay()) {
					Theme.textCentered(g, font, "Not enough chips: sitting out", cx, by + 6, Theme.TEXT_DIM);
				} else if (me.hasBet()) {
					Theme.textCentered(g, font, "Waiting for the others to bet", cx, by + 6, Theme.TEXT_DIM);
				} else {
					betControls(g, me, cx, by);
				}
			}
			case REVEAL -> Theme.textCentered(g, font, "Shuffling...", cx, by + 6, Theme.TEXT_DIM);
			case PLAYING -> {
				if (game.turnSeat() == game.meIndex() && now >= lastCardTime()) {
					int bw = 64, gap = 6;
					int x = cx - (bw * 4 + gap * 3) / 2;
					button(g, "hit", "Hit", x, by, bw, 20, UiScreen.Style.PRIMARY, game.canHit(), game::hit);
					button(g, "stand", "Stand", x + (bw + gap), by, bw, 20, UiScreen.Style.SECONDARY, game.canHit(), game::stand);
					button(g, "double", "Double", x + 2 * (bw + gap), by, bw, 20, UiScreen.Style.SECONDARY, game.canDouble(), game::doubleDown);
					button(g, "split", "Split", x + 3 * (bw + gap), by, bw, 20, UiScreen.Style.SECONDARY, game.canSplit(), game::split);
				} else if (game.turnSeat() == game.meIndex()) {
					Theme.textCentered(g, font, "Dealing...", cx, by + 6, Theme.TEXT_DIM);
				} else {
					String who = game.turnSeat() >= 0 ? game.seats().get(game.turnSeat()).name() : "the dealer";
					Theme.textCentered(g, font, "Waiting for " + who + dots(now), cx, by + 6, Theme.TEXT_DIM);
				}
			}
		}
	}

	private long lastCardTime() {
		long t = 0;
		for (Seat s : game.seats()) {
			for (Hand h : s.hands()) {
				for (int c = 0; c < h.cards().size(); c++) t = Math.max(t, h.dealtAt(c));
			}
		}
		Hand d = game.dealer();
		for (int c = 0; c < Math.min(2, d.cards().size()); c++) t = Math.max(t, d.dealtAt(c));
		return t + FLY_MS / 2;
	}

	private static String dots(long now) {
		return ".".repeat((int) ((now / 400) % 4));
	}

	private String spectatorLine() {
		return switch (game.phase()) {
			case BETTING -> "Players are betting";
			case REVEAL -> "Shuffling";
			case PLAYING -> game.turnSeat() >= 0 ? game.seats().get(game.turnSeat()).name() + " is playing" : "The dealer is playing";
			case OVER -> game.statusLine();
		};
	}

	private void betControls(Gfx g, Seat me, int cx, int by) {
		pendingBet = Math.min(pendingBet, me.chips());
		int r = 10, gap = 6;
		int chipsW = CHIP_VALUES.length * (r * 2) + (CHIP_VALUES.length - 1) * gap;
		int fieldW = 48;
		int totalW = chipsW + 10 + fieldW + 6 + 50 + 6 + 96;
		int x = cx - totalW / 2;
		Theme.beginBatch();
		for (int i = 0; i < CHIP_VALUES.length; i++) {
			int ccx = x + r + i * (r * 2 + gap), ccy = by + 10;
			boolean can = pendingBet + CHIP_VALUES[i] <= me.chips();
			float hv = hoverAnim("chip" + i, can && isHovered(ccx - r, ccy - r, r * 2, r * 2));
			int col = can ? CHIP_COLORS[i] : Theme.lerp(CHIP_COLORS[i], Theme.PANEL, 0.7f);
			int lift = Math.round(hv * 2);
			Theme.dot(g, ccx, ccy - lift, r, Theme.lerp(col, 0xFFFFFFFF, 0.6f));
			Theme.dot(g, ccx, ccy - lift, r - 2, col);
			Theme.dot(g, ccx, ccy - lift, r - 5, Theme.lerp(col, 0xFF000000, 0.2f));
		}
		Theme.endBatch(g);
		for (int i = 0; i < CHIP_VALUES.length; i++) {
			int ccx = x + r + i * (r * 2 + gap), ccy = by + 10;
			boolean can = pendingBet + CHIP_VALUES[i] <= me.chips();
			String v = String.valueOf(CHIP_VALUES[i]);
			Theme.textCentered(g, font, v, ccx + 1, ccy - 4, can ? 0xFFFFFFFF : Theme.TEXT_FAINT);
			final int add = CHIP_VALUES[i];
			if (can) clickable(ccx - r, ccy - r, r * 2, r * 2, () -> pendingBet += add);
		}
		int bx = x + chipsW + 10;
		// or type any bet
		amountField(g, "bet", bx, by + 2, fieldW, 16, pendingBet, me.chips(), true, v -> pendingBet = v);
		bx += fieldW + 6;
		button(g, "clear", "Clear", bx, by, 50, 20, UiScreen.Style.GHOST, pendingBet > 0, () -> pendingBet = 0);
		boolean ok = pendingBet >= BlackjackSession.MIN_BET;
		String label = ok ? "Bet " + pendingBet : "Min bet " + BlackjackSession.MIN_BET;
		button(g, "bet", label, bx + 56, by, 96, 20, UiScreen.Style.SUCCESS, ok, () -> game.placeBet(pendingBet));
	}
}
