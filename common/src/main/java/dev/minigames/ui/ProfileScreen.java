package dev.minigames.ui;

import java.util.List;
import java.util.Map;

import dev.minigames.MinigamesClient;
import dev.minigames.MinigamesState;
import dev.minigames.Profiles;
import dev.minigames.Profiles.Profile;
import dev.minigames.Stats;
import dev.minigames.chat.ChatState;
import dev.minigames.game.Games;
import dev.minigames.game.MiniGame;
import dev.minigames.mc.Gfx;
import dev.minigames.net.RelayConnection;
import net.minecraft.client.gui.screens.Screen;

/**
 * A player's profile card: chips and casino rank, wins per game, best scores and favourite game from the
 * relay, plus my own record against them (kept on this computer). Opened by clicking a name in the friends
 * list, the chat or a leaderboard; Back returns to where it was opened from.
 */
public final class ProfileScreen extends UiScreen {
	private static final int GOLD = 0xFFFFD770;

	/** CI screenshot check only: draw as if online. */
	public static boolean preview;

	private final String name;
	private final Screen back;
	private static int sendAmount = 100;
	/** Pranks anyone can buy: relay effect id, label, price in chips (the relay has the real prices). */
	private static final String[][] PRANK_SHOP = {{"sound", "Sound", "1000"}, {"james", "James 5s", "5000"}, {"hotbar", "Hotbar 5s", "5000"},
			{"potato", "Potato 5s", "5000"}, {"timeout", "Time out", "25000"}};
	private int px, py, pw, ph;

	public ProfileScreen(String name, Screen back) {
		super(name);
		this.name = name;
		this.back = back;
	}

	/** Opens a profile on top of the current screen. */
	public static void open(String name) {
		dev.minigames.mc.Mc.setScreen(new ProfileScreen(name, dev.minigames.mc.Mc.screen()));
	}

	private static Profiles profiles() {
		return MinigamesClient.state().profiles();
	}

	private void goBack() {
		dev.minigames.mc.Mc.setScreen(back instanceof ProfileScreen || back == null ? new MenuScreen() : back);
	}

	@Override
	public void onClose() {
		goBack();
	}

	@Override
	protected void drawContents(Gfx g) {
		pw = Math.min(430, width - 20);
		ph = Math.min(260, height - 20);
		px = (width - pw) / 2;
		py = (height - ph) / 2;
		panel(px, py, pw, ph);
		Theme.panel(g, px, py, pw, ph, 12);

		boolean online = preview || MinigamesClient.connection().status() == RelayConnection.Status.ONLINE;
		if (online && !preview) profiles().request(name);
		Profile p = profiles().get(name);
		boolean me = name.equalsIgnoreCase(MinigamesState.myName());

		// header: avatar, name, where they are
		int color = p != null ? ChatState.shopColor(p.color(), name) : ChatState.nameColor(name);
		Theme.bevel(g, px + 14, py + 10, 24, 24, 4, color, Theme.lerp(color, 0xFF000000, 0.5f));
		Theme.textScaled(g, font, name.substring(0, 1).toUpperCase(), px + 14 + 12 - font.width(name.substring(0, 1).toUpperCase()) * 0.75f, py + 16, 1.5f, 0xFFFFFFFF);
		String shownName = p != null ? p.name() : name;
		String fitName = Theme.fit(font, shownName, pw / 2);
		Theme.textScaled(g, font, fitName, px + 46, py + 10, 1.35f, p != null && p.color() != -2 ? color : Theme.TEXT);
		if (p != null && !p.title().isEmpty()) {
			Theme.text(g, font, Theme.fit(font, p.title(), pw / 4), px + 46 + Math.round(font.width(fitName) * 1.35f) + 6, py + 13, 0xFFE9C46A);
		}
		String where;
		int whereColor;
		if (p == null) {
			where = !online ? "Offline: connect to see their profile" : profiles().timedOut(name) ? "Profiles need the updated relay" : "Loading...";
			whereColor = Theme.TEXT_FAINT;
		} else if (p.online()) {
			MiniGame playing = p.playing().isEmpty() ? null : Games.byId(p.playing());
			where = playing != null ? "Online  ·  playing " + playing.name() : "Online";
			whereColor = Theme.GREEN;
		} else {
			where = p.known() ? "Offline" : "No games on record yet";
			whereColor = Theme.TEXT_FAINT;
		}
		Theme.text(g, font, Theme.fit(font, where, pw - 46 - 130), px + 46, py + 25, whereColor);
		button(g, "back", "Back", px + pw - 16 - 50, py + 12, 50, 16, UiScreen.Style.SECONDARY, true, this::goBack);
		if (!me) {
			button(g, "dm", "Message", px + pw - 16 - 50 - 6 - 60, py + 12, 60, 16, UiScreen.Style.PRIMARY, online, () -> {
				MenuScreen m = new MenuScreen();
				m.openDm(name);
				dev.minigames.mc.Mc.setScreen(m);
			});
		}
		g.fill(px + 1, py + 40, px + pw - 1, py + 41, Theme.PANEL_EDGE);

		int top = py + 50, bottom = py + ph - 12;
		int lx = px + 14, lw = Math.round((pw - 28) * 0.52f);
		int rx = lx + lw + 12, rw = px + pw - 14 - rx;

		// left: three tiles, my record against them, best scores
		int tileW = (lw - 8) / 3, tileH = 34;
		String chips = p == null || p.chips() < 0 ? "-" : String.valueOf(p.chips());
		String chipsSub = p != null && p.chipsRank() > 0 ? "chips  ·  #" + p.chipsRank() : "chips";
		String wins = p == null ? "-" : String.valueOf(p.totalWins());
		MiniGame fav = p == null || p.favourite().isEmpty() ? null : Games.byId(p.favourite());
		tile(g, lx, top, tileW, tileH, chips, chipsSub, GOLD);
		tile(g, lx + tileW + 4, top, tileW, tileH, wins, "wins", Theme.GREEN);
		tile(g, lx + (tileW + 4) * 2, top, tileW, tileH, fav == null ? "-" : fav.name(), "favourite", fav == null ? Theme.TEXT : fav.accent());
		int y = top + tileH + 10;

		if (!me) {
			Theme.text(g, font, "YOU VS " + name.toUpperCase(), lx, y, Theme.TEXT_FAINT);
			y += 12;
			Stats.Opponent o = null;
			for (Stats.Opponent op : Stats.opponents()) {
				if (op.name.equalsIgnoreCase(name)) o = op;
			}
			Theme.card(g, lx, y, lw, 30, 6, Theme.SURFACE, Theme.SURFACE_EDGE);
			if (o == null || o.total() == 0) {
				Theme.text(g, font, Theme.fit(font, "You haven't played each other yet", lw - 16), lx + 8, y + 11, Theme.TEXT_DIM);
			} else {
				int nx = lx + 8;
				nx = big(g, nx, y + 8, o.wins, "W", Theme.GREEN);
				nx = big(g, nx, y + 8, o.losses, "L", Theme.RED);
				nx = big(g, nx, y + 8, o.draws, "D", Theme.TEXT_DIM);
				String last = "last " + Stats.ago(o.lastPlayed);
				Theme.text(g, font, Theme.fit(font, last, lx + lw - 8 - nx), lx + lw - 8 - font.width(Theme.fit(font, last, lx + lw - 8 - nx)), y + 11, Theme.TEXT_FAINT);
			}
			y += 38;

			// send chips: only to someone online, and I keep the refill amount
			if (p != null && p.online()) {
				dev.minigames.ChipWallet w = MinigamesClient.state().wallet();
				int most = preview ? 2350 : w.sendable();
				Theme.text(g, font, "SEND CHIPS", lx, y, Theme.TEXT_FAINT);
				y += 11;
				sendAmount = Math.max(1, Math.min(sendAmount, Math.max(1, most)));
				int fw = 64, bw = lw - fw - 4;
				boolean can = (preview || w.known()) && most >= 1;
				amountField(g, "send", lx, y, fw, 16, sendAmount, Math.max(1, most), can, v -> sendAmount = Math.max(1, v));
				String label = !can ? "Need over " + w.refill() + " chips" : armed("send") ? "Send " + sendAmount + "? Click again" : "Send " + sendAmount + " to " + name;
				button(g, "send", Theme.fit(font, label, bw - 10), lx + fw + 4, y, bw, 16, UiScreen.Style.SUCCESS, can,
						() -> confirmClick("send", () -> w.send(name, sendAmount)));
				y += 24;
				String err = MinigamesClient.state().recentError();
				if (!err.isEmpty() && y + 10 < bottom) {
					Theme.text(g, font, Theme.fit(font, err, lw), lx, y - 4, Theme.RED);
					y += 8;
				}

				// pranks anyone can buy: the chips are spent, and they're told who did it
				Theme.text(g, font, "PRANK " + name.toUpperCase(), lx, y, Theme.TEXT_FAINT);
				y += 11;
				int chipsNow = preview ? 30_000 : w.chips();
				int pbw = (lw - 4 * 3) / PRANK_SHOP.length;
				for (int i = 0; i < PRANK_SHOP.length; i++) {
					String[] item = PRANK_SHOP[i];
					int price = Integer.parseInt(item[2]), bx = lx + i * (pbw + 3);
					boolean afford = (preview || w.known()) && chipsNow >= price;
					String key = "prank:" + item[0];
					button(g, key, armed(key) ? "Sure?" : Theme.fit(font, item[1], pbw - 6), bx, y, pbw, 16,
							item[0].equals("timeout") ? UiScreen.Style.DANGER : UiScreen.Style.PRIMARY, afford,
							() -> confirmClick(key, () -> w.prank(name, item[0])));
					String cost = price >= 1000 ? price / 1000 + "k" : String.valueOf(price);
					Theme.textCentered(g, font, cost, bx + pbw / 2, y + 19, afford ? GOLD : Theme.TEXT_FAINT);
				}
				y += 34;
			}
		}

		if (p != null && y + 22 < bottom) {
			Theme.text(g, font, "BEST SCORES", lx, y, Theme.TEXT_FAINT);
			y += 12;
			boolean any = false;
			for (Map.Entry<String, Integer> e : Profiles.sorted(p.bests())) {
				MiniGame game = Games.byId(e.getKey());
				if (game == null || y + 10 > bottom) continue;
				statRow(g, lx, y, lw, game.name(), String.valueOf(e.getValue()), game.accent());
				y += 11;
				any = true;
			}
			if (p.jamesTime() > 0 && y + 10 <= bottom) {
				statRow(g, lx, y, lw, "James Mode", LeaderboardPanel.time(p.jamesTime()), 0xFFB388FF);
				y += 11;
				any = true;
			}
			if (!any) Theme.text(g, font, "None yet", lx, y, Theme.TEXT_DIM);
		}

		// right: wins per game
		g.fill(rx - 7, top, rx - 6, bottom, Theme.PANEL_EDGE);
		Theme.text(g, font, "WINS BY GAME", rx, top, Theme.TEXT_FAINT);
		int ry = top + 13;
		if (p == null) return;
		List<Map.Entry<String, Integer>> list = Profiles.sorted(p.wins());
		list.removeIf(e -> e.getValue() <= 0);
		if (list.isEmpty()) {
			Theme.text(g, font, Theme.fit(font, "No wins against friends yet", rw), rx, ry, Theme.TEXT_DIM);
			return;
		}
		int max = list.get(0).getValue();
		for (Map.Entry<String, Integer> e : list) {
			if (ry + 18 > bottom) break;
			String id = e.getKey();
			boolean team = id.endsWith("_team");
			MiniGame game = Games.byId(team ? id.substring(0, id.length() - 5) : id);
			String label = game == null ? id : (team ? "2v2 " : "") + game.name();
			int accent = game == null ? Theme.ACCENT : game.accent();
			String n = String.valueOf(e.getValue());
			Theme.text(g, font, Theme.fit(font, label, rw - font.width(n) - 8), rx, ry, Theme.TEXT);
			Theme.text(g, font, n, rx + rw - font.width(n), ry, Theme.TEXT_DIM);
			int bw = Math.max(2, Math.round((rw) * (e.getValue() / (float) Math.max(1, max))));
			Theme.roundRect(g, rx, ry + 10, rw, 3, 1, Theme.TRACK);
			Theme.roundRect(g, rx, ry + 10, bw, 3, 1, accent);
			ry += 18;
		}
	}

	private void tile(Gfx g, int x, int y, int w, int h, String value, String sub, int color) {
		Theme.bevel(g, x, y, w, h, 4, Theme.SURFACE, Theme.SURFACE_EDGE);
		float scale = Math.min(1.25f, (w - 10) / (float) Math.max(1, font.width(value)));
		Theme.textScaled(g, font, value, x + w / 2f - font.width(value) * scale / 2f, y + 7, scale, color);
		Theme.textCentered(g, font, Theme.fit(font, sub, w - 6), x + w / 2, y + h - 11, Theme.TEXT_FAINT);
	}

	private void statRow(Gfx g, int x, int y, int w, String label, String value, int accent) {
		Theme.roundRect(g, x, y + 2, 3, 5, 1, accent);
		Theme.text(g, font, Theme.fit(font, label, w - font.width(value) - 14), x + 7, y, Theme.TEXT);
		Theme.text(g, font, value, x + w - font.width(value), y, Theme.TEXT_DIM);
	}

	private int big(Gfx g, int x, int y, int n, String letter, int color) {
		String s = String.valueOf(n);
		Theme.textScaled(g, font, s, x, y, 1.5f, color);
		int w = Math.round(font.width(s) * 1.5f);
		Theme.text(g, font, letter, x + w + 2, y + 4, Theme.lerp(color, Theme.TEXT_FAINT, 0.5f));
		return x + w + 2 + font.width(letter) + 10;
	}
}
