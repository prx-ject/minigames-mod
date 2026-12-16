package dev.minigames.ui;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.List;

import dev.minigames.ChipHistory;
import dev.minigames.MinigamesClient;
import dev.minigames.chat.ChatState;
import dev.minigames.mc.Gfx;
import net.minecraft.client.gui.screens.Screen;

/**
 * Where a player's chips came from: totals per game on the left, every bet, win, gift and top-up on the
 * right (newest first). The relay keeps the history; this screen only shows it.
 */
public final class ChipHistoryScreen extends UiScreen {
	/** CI screenshot check only: draw made-up history without the relay. */
	public static boolean preview;

	private final String who;
	private final Screen back;
	private float scroll, scrollTarget;

	/** who: the player to show, or null for your own. */
	public ChipHistoryScreen(String who, Screen back) {
		super("Chip history");
		this.who = who;
		this.back = back;
		backAction = this::goBack;
		if (preview) history().preview(who != null);
		else history().request(who);
	}

	/** Opens a history on top of the current screen. */
	public static void open(String who) {
		dev.minigames.mc.Mc.setScreen(new ChipHistoryScreen(who, dev.minigames.mc.Mc.screen()));
	}

	private static ChipHistory history() {
		return MinigamesClient.state().chipHistory();
	}

	private void goBack() {
		dev.minigames.mc.Mc.setScreen(back == null || back instanceof ChipHistoryScreen ? new MenuScreen() : back);
	}

	@Override
	public void onClose() {
		goBack();
	}

	@Override
	protected void drawContents(Gfx g) {
		ChipHistory h = history();
		String sub = who == null ? "Where your chips came from" : "Where " + (h.known() ? h.name() : who) + "'s chips came from";
		int[] f = casinoFrame(g, "Chip history", sub, 500, 290);
		int px = f[0], py = f[1], pw = f[2], ph = f[3];
		int x = px + 16, w = pw - 32, top = py + 44, bottom = py + ph - 14;

		if (!h.known()) {
			String msg = h.waiting() ? "Loading..." : MinigamesClient.connection().status() != dev.minigames.net.RelayConnection.Status.ONLINE
					? "Offline" : "Chip history needs the updated relay";
			Theme.textCentered(g, font, msg, px + pw / 2, py + ph / 2 - 4, Theme.TEXT_DIM);
			drawError(g, px, py, pw, ph);
			return;
		}

		// the wallet now, and a refresh button
		String now = h.chips() < 0 ? "No wallet yet" : String.format("%,d chips now", h.chips());
		Theme.text(g, font, now, x, top, Theme.AMBER);
		button(g, "refresh", "Refresh", x + w - 56, top - 3, 56, 14, UiScreen.Style.GHOST, true, () -> {
			scroll = scrollTarget = 0;
			history().request(who);
		});
		int y = top + 14;

		// anything that stands out (only sent when looking at someone else)
		for (ChipHistory.Flag fl : h.flags()) {
			if (y > top + 14 + 3 * 11) break;
			Theme.text(g, font, Theme.fit(font, "! " + fl.text(), w), x, y, Theme.AMBER);
			y += 11;
		}
		y += 4;

		// left: totals per game
		int lw = Math.min(170, w * 2 / 5), rx = x + lw + 14, rw = x + w - rx;
		g.fill(rx - 7, y, rx - 6, bottom, Theme.PANEL_EDGE);
		Theme.text(g, font, "BY GAME", x, y, Theme.TEXT_FAINT);
		Theme.text(g, font, "NET", x + lw - font.width("NET"), y, Theme.TEXT_FAINT);
		int ty = y + 13;
		List<ChipHistory.Total> totals = h.totals();
		for (ChipHistory.Total t : totals) {
			if (ty + 10 > bottom) break;
			String net = signed(t.net());
			int nw = font.width(net);
			String plays = t.plays() == 1 ? "1 time" : t.plays() + " times";
			String label = ChipHistory.label(t.game());
			Theme.text(g, font, Theme.fit(font, label, lw - nw - 8), x, ty, Theme.TEXT);
			int after = x + font.width(label) + 6;
			if (after + font.width(plays) < x + lw - nw - 8) Theme.text(g, font, plays, after, ty, Theme.TEXT_FAINT);
			Theme.text(g, font, net, x + lw - nw, ty, netColor(t.net()));
			ty += 12;
		}
		if (totals.isEmpty()) Theme.text(g, font, "Nothing yet", x, ty, Theme.TEXT_DIM);

		// right: every change, newest first
		Theme.text(g, font, "RECENT", rx, y, Theme.TEXT_FAINT);
		int balX = rx + rw - 52;
		Theme.text(g, font, "BALANCE", rx + rw - font.width("BALANCE"), y, Theme.TEXT_FAINT);
		List<ChipHistory.Line> lines = h.lines();
		int rowH = 12, listTop = y + 13, viewH = bottom - listTop;
		float maxScroll = Math.max(0, lines.size() * rowH - viewH);
		scrollTarget = Math.max(0, Math.min(maxScroll, scrollTarget));
		scroll = Theme.approach(scroll, scrollTarget, dt, 20f);
		g.enableScissor(rx, listTop, rx + rw, bottom);
		int ly = listTop - Math.round(scroll);
		for (ChipHistory.Line l : lines) {
			if (ly + rowH >= listTop && ly <= bottom) {
				Theme.text(g, font, when(l.at()), rx, ly, Theme.TEXT_FAINT);
				String bal = String.format("%,d", l.balance());
				Theme.text(g, font, bal, rx + rw - font.width(bal), ly, Theme.TEXT_FAINT);
				String net = signed(l.net());
				int netRight = balX - 6;
				Theme.text(g, font, net, netRight - font.width(net), ly, netColor(l.net()));
				int wx = rx + 40, wEnd = netRight - font.width(net) - 6;
				String what = what(l);
				Theme.text(g, font, Theme.fit(font, what, wEnd - wx), wx, ly, Theme.TEXT);
				if (!l.who().isEmpty()) {
					int nx = wx + font.width(what) + 4;
					if (nx + font.width(l.who()) < wEnd) Theme.text(g, font, l.who(), nx, ly, ChatState.nameColor(l.who()));
				}
			}
			ly += rowH;
		}
		g.disableScissor();
		if (lines.isEmpty()) {
			Theme.text(g, font, "No bets or wins yet", rx, listTop, Theme.TEXT_DIM);
			Theme.text(g, font, Theme.fit(font, "History starts from the relay update", rw), rx, listTop + 12, Theme.TEXT_FAINT);
		}
		drawError(g, px, py, pw, ph);
	}

	private void drawError(Gfx g, int px, int py, int pw, int ph) {
		String err = MinigamesClient.state().recentError();
		if (!err.isEmpty()) Theme.textCentered(g, font, Theme.fit(font, err, pw - 40), px + pw / 2, py + ph - 11, Theme.RED);
	}

	/** "Coinflip (bet 500)", "Gift from", "Staff ·" and so on; the name, if any, is drawn after it. */
	private static String what(ChipHistory.Line l) {
		String label = ChipHistory.label(l.game());
		boolean both = l.bet() > 0 && l.win() > 0;
		if (!l.who().isEmpty()) {
			return switch (l.game()) {
				case "gift" -> l.net() >= 0 ? "Gift from" : "Gift to";
				case "wager" -> l.net() >= 0 ? "Wager won vs" : "Wager vs";
				default -> label + " ·";
			};
		}
		return both ? label + "  bet " + String.format("%,d", l.bet()) : label;
	}

	private static String signed(long n) {
		return (n > 0 ? "+" : n < 0 ? "-" : "") + String.format("%,d", Math.abs(n));
	}

	private static int netColor(long n) {
		return n > 0 ? Theme.GREEN : n < 0 ? Theme.RED : Theme.TEXT_DIM;
	}

	private static String when(long at) {
		Calendar a = Calendar.getInstance(), b = Calendar.getInstance();
		a.setTimeInMillis(at);
		boolean today = a.get(Calendar.YEAR) == b.get(Calendar.YEAR) && a.get(Calendar.DAY_OF_YEAR) == b.get(Calendar.DAY_OF_YEAR);
		return new SimpleDateFormat(today ? "HH:mm" : "MMM d").format(new Date(at));
	}

	@Override
	public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
		scrollTarget -= (float) scrollY * 24;
		return true;
	}
}
