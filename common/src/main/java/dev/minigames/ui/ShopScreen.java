package dev.minigames.ui;

import java.util.ArrayList;
import java.util.List;

import dev.minigames.MinigamesClient;
import dev.minigames.MinigamesState;
import dev.minigames.Shop;
import dev.minigames.chat.ChatState;
import dev.minigames.mc.Gfx;

/**
 * The chip shop: spend chips on a name colour for chat, a title beside your name, or card backs. Buying
 * takes two clicks; owned things can be put on and taken off for free. The relay keeps it all (see
 * {@link Shop}).
 */
public final class ShopScreen extends UiScreen {
	private static final String[] TABS = {"Name colours", "Titles", "Card backs"};
	private static final int GOLD = 0xFFE9C46A;

	/** CI screenshot check only: draw without the relay, with 1000 chips. */
	public static boolean preview;

	private static int tab;

	public ShopScreen() {
		super("Chip shop");
		shop().request();
	}

	private static Shop shop() {
		return MinigamesClient.state().shop();
	}

	@Override
	protected void drawContents(Gfx g) {
		int[] f = casinoFrame(g, "Chip shop", "Spend chips on looks", 480, 280);
		int px = f[0], py = f[1], pw = f[2], ph = f[3];
		if (!preview && casinoOffline(g, "The chip shop", px, py, pw, ph)) return;
		Shop sh = shop();
		int chips = preview ? 1000 : MinigamesClient.state().wallet().chips();
		if (MinigamesClient.config().experimentalUi) {
			chipsPill(g, px + pw - 16 - 50 - 6, py + 12, chips);
		} else {
			String c = chips + " chips";
			Theme.text(g, font, c, px + pw - 16 - 50 - 10 - font.width(c), py + 17, Theme.AMBER);
		}

		// the tabs
		int x = px + 16, y = py + 44, w = pw - 32, h = 16;
		int seg = Math.min(110, (w - 4) / TABS.length);
		Theme.beginBatch();
		Theme.card(g, x, y, seg * TABS.length + 4, h, h / 2, Theme.SURFACE, Theme.SURFACE_EDGE);
		for (int i = 0; i < TABS.length; i++) {
			int sx = x + 2 + i * seg;
			float hv = hoverAnim("tab" + i, isHovered(sx, y, seg, h));
			if (i == tab) Theme.roundRect(g, sx, y + 2, seg, h - 4, (h - 4) / 2, Theme.lerp(Theme.ACCENT, 0xFF000000, 0.25f));
			else if (hv > 0.01f) Theme.roundRect(g, sx, y + 2, seg, h - 4, (h - 4) / 2, Theme.alpha(Theme.SURFACE_HOVER, hv));
		}
		Theme.endBatch(g);
		for (int i = 0; i < TABS.length; i++) {
			int sx = x + 2 + i * seg;
			Theme.textCentered(g, font, TABS[i], sx + seg / 2, y + (h - 8) / 2, i == tab ? Theme.ON_ACCENT : Theme.TEXT_DIM);
			final int idx = i;
			clickable(sx, y, seg, h, () -> tab = idx);
		}
		String hint = switch (tab) {
			case 0 -> "Your name in chat and on your profile";
			case 1 -> "Shown beside your name";
			default -> "On every card game you play";
		};
		Theme.text(g, font, Theme.fit(font, hint, w - seg * TABS.length - 16), x + seg * TABS.length + 14, y + 4, Theme.TEXT_FAINT);
		y += h + 10;

		if (!sh.known() && !preview) {
			Theme.textCentered(g, font, "Loading the shop...", px + pw / 2, y + 30, Theme.TEXT_DIM);
			return;
		}
		String kind = Shop.KINDS[tab];
		List<Shop.Item> list = new ArrayList<>();
		for (Shop.Item i : sh.items()) if (i.kind().equals(kind)) list.add(i);

		int cols = 3, gap = 6;
		int cw = (w - gap * (cols - 1)) / cols;
		int rows = Math.max(1, (list.size() + cols - 1) / cols);
		int chh = Math.max(34, Math.min(50, (py + ph - 12 - y - gap * (rows - 1)) / rows));
		String me = MinigamesState.myName();
		if (me == null || me.isEmpty()) me = "You";
		Cards.begin();
		boolean anyCards = false;
		for (int i = 0; i < list.size(); i++) {
			Shop.Item it = list.get(i);
			int tx = x + (i % cols) * (cw + gap), ty = y + (i / cols) * (chh + gap);
			if (ty + chh > py + ph - 6) break;
			boolean owns = sh.owns(it.id()) || preview && i == 0;
			boolean on = it.id().equals(sh.equipped(kind));
			float hv = hoverAnim("item:" + it.id(), isHovered(tx, ty, cw, chh));
			Theme.card(g, tx, ty, cw, chh, 4, Theme.lerp(Theme.SURFACE, Theme.SURFACE_HOVER, hv), on ? GOLD : Theme.lerp(Theme.SURFACE_EDGE, Theme.ACCENT, 0.3f * hv));
			// the preview
			int textX = tx + 6;
			if (kind.equals("color")) {
				int col = ChatState.shopColor(it.color(), me);
				Theme.text(g, font, Theme.fit(font, me, cw - 12), textX, ty + 6, col);
			} else if (kind.equals("title")) {
				Theme.text(g, font, Theme.fit(font, it.text(), cw - 12), textX, ty + 6, GOLD);
			} else {
				int bw = 12, bh = 17;
				Cards.setBack(it.text());
				Cards.card(0, false, tx + 6, ty + 5, bw, bh, 1f);
				anyCards = true;
				textX = tx + 6 + bw + 6;
				Theme.text(g, font, Theme.fit(font, it.name().replace(" card backs", ""), tx + cw - 6 - textX), textX, ty + 6, Theme.TEXT);
			}
			if (!kind.equals("cardback")) {
				String name = kind.equals("color") ? it.name().replace(" name", "") : "";
				if (!name.isEmpty()) Theme.text(g, font, name, tx + cw - 6 - font.width(name), ty + 6, Theme.TEXT_FAINT);
			}
			// the button
			int by = ty + chh - 18, bw = cw - 12;
			String key = "buy:" + it.id();
			if (!owns) {
				boolean can = chips >= it.price() && !sh.busy();
				String label = armed(key) ? "Buy for " + it.price() + "?" : String.format("%,d chips", it.price());
				button(g, key, label, tx + 6, by, bw, 14, armed(key) ? UiScreen.Style.SUCCESS : UiScreen.Style.PRIMARY, can,
						() -> confirmClick(key, () -> sh.buy(it.id())));
			} else if (on) {
				button(g, "off:" + it.id(), "On  ·  take off", tx + 6, by, bw, 14, UiScreen.Style.GHOST, !sh.busy(), () -> sh.equip(kind, null));
			} else {
				button(g, "on:" + it.id(), "Put on", tx + 6, by, bw, 14, UiScreen.Style.SECONDARY, !sh.busy(), () -> sh.equip(kind, it.id()));
			}
		}
		Cards.useBack(sh.backId());
		if (anyCards) Cards.flush(g, font);

		String err = MinigamesClient.state().recentError();
		if (!err.isEmpty()) Theme.textCentered(g, font, Theme.fit(font, err, pw - 40), px + pw / 2, py + ph - 10, Theme.RED);
	}
}
