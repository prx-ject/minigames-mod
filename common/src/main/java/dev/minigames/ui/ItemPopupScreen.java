package dev.minigames.ui;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

import dev.minigames.MinigamesClient;
import dev.minigames.chat.ItemCard;
import dev.minigames.chat.ItemShare;
import dev.minigames.mc.Gfx;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.world.item.ItemStack;

/**
 * A showcased item, opened by clicking it in either chat: a big icon, its name in its rarity colour,
 * enchantments and the rest of its tooltip, and durability. Drawn over the screen it was opened from,
 * which comes back when it closes (Esc, the Close button or a click outside).
 */
public final class ItemPopupScreen extends UiScreen {
	/** "Sharpness V", "Mending", "Curse of Vanishing": short title-case lines, optionally with a level. */
	private static final Pattern ENCHANT = Pattern.compile("^[A-Z][A-Za-z' -]{1,30}( (I|II|III|IV|V|VI|VII|VIII|IX|X|\\d{1,3}))?$");
	private static final int MAX_LINES = 18;

	private final Screen parent;
	private final ItemCard card;
	private final String from;
	private boolean parentFailed;
	private float shownH = -1;

	public ItemPopupScreen(Screen parent, ItemCard card, String from) {
		super("Item");
		this.parent = parent instanceof ItemPopupScreen p ? p.parent : parent;
		this.card = card;
		this.from = from == null ? "" : from;
	}

	@Override
	public void extractBackground(Gfx g, int mouseX, int mouseY, float partialTick) {
		if (parent != null && !parentFailed) {
			try {
				dev.minigames.mc.Mc.renderScreen(parent, g, partialTick);
			} catch (RuntimeException e) {
				parentFailed = true;
				MinigamesClient.LOGGER.warn("Minigames: couldn't draw the screen behind the item pop-up", e);
			}
			g.nextStratum();
		}
		super.extractBackground(g, mouseX, mouseY, partialTick);
	}

	@Override
	public void resize(int w, int h) {
		super.resize(w, h);
		if (parent != null) dev.minigames.mc.Mc.resizeScreen(parent, w, h);
	}

	@Override
	public void onClose() {
		dev.minigames.mc.Mc.setScreen(parent);
	}

	private record Line(String text, int color) {
	}

	@Override
	protected void drawContents(Gfx g) {
		int pw = Math.min(260, width - 24);
		int inner = pw - 28;
		int textX = 14 + 44 + 10; // beside the icon
		int nameW = pw - textX - 14;

		// enchantments first (coloured), then the rest of the tooltip
		List<Line> lines = new ArrayList<>();
		boolean enchants = true;
		for (String l : card.lines()) {
			if (l.endsWith(":")) enchants = false;
			boolean ench = enchants && ENCHANT.matcher(l).matches();
			int color = !ench ? Theme.TEXT_DIM : l.toLowerCase(Locale.ROOT).startsWith("curse of") ? 0xFFFF7A7A : 0xFFC7B5FF;
			for (String part : Theme.wrap(font, l, inner - 16, 2)) {
				if (lines.size() < MAX_LINES) lines.add(new Line(part, color));
			}
		}

		int h = 14 + 44 + 12;
		if (!lines.isEmpty()) h += 16 + lines.size() * 10 + 10;
		if (card.maxDamage() > 0) h += 22;
		h += 20 + 14;
		shownH = shownH < 0 ? h : Theme.approach(shownH, h, dt, 16f);
		int ph = Math.round(shownH);
		int px = (width - pw) / 2, py = (height - ph) / 2;
		int x = px + 14;

		// a click outside closes; clicks on the panel do nothing (registered first = checked last)
		clickable(0, 0, width, height, this::onClose);
		clickable(px, py, pw, ph, () -> {
		});

		int rarity = Theme.rarity(card.rarity());
		int iconY = py + 14;
		int y = iconY + 44 + 12;
		int detailsY = y;
		if (!lines.isEmpty()) y += 16 + lines.size() * 10 + 10;
		int barY = y;

		g.enableScissor(px - 10, py - 10, px + pw + 10, py + ph + 12);
		Theme.beginBatch();
		Theme.panel(g, px, py, pw, ph, 12);
		int edge = Theme.lerp(Theme.SURFACE_EDGE, rarity, card.rarity().equals("common") ? 0.2f : 0.6f);
		Theme.card(g, x, iconY, 44, 44, 8, Theme.SURFACE, edge);
		if (!lines.isEmpty()) Theme.card(g, x, detailsY, inner, lines.size() * 10 + 20, 8, Theme.SURFACE, Theme.SURFACE_EDGE);
		if (card.maxDamage() > 0) {
			float d = card.durability();
			Theme.roundRect(g, x, barY + 12, inner, 5, 2, Theme.TRACK);
			int fw = Math.round(inner * d);
			if (fw >= 2) Theme.roundRect(g, x, barY + 12, fw, 5, 2, durabilityColor(d));
		}
		Theme.endBatch(g);

		// the item, twice its normal size
		ItemStack icon = ItemShare.icon(card);
		g.pose().pushMatrix();
		g.pose().translate(x + 6, iconY + 6);
		g.pose().scale(2f, 2f);
		g.item(icon, 0, 0);
		g.pose().popMatrix();

		// name, count and rarity, who showed it
		Theme.textScaled(g, font, Theme.fit(font, card.name(), Math.round(nameW / 1.2f)), px + textX, iconY + 3, 1.2f, rarity);
		String sub = (card.count() > 1 ? "x" + card.count() + "  ·  " : "") + cap(card.rarity());
		boolean missing = icon.is(net.minecraft.world.item.Items.BARRIER) && !card.id().equals("minecraft:barrier");
		if (missing) sub = "Not in this Minecraft version";
		Theme.text(g, font, Theme.fit(font, sub, nameW), px + textX, iconY + 19, missing ? Theme.TEXT_FAINT : Theme.TEXT_DIM);
		if (!from.isEmpty()) Theme.text(g, font, Theme.fit(font, "Shown by " + from, nameW), px + textX, iconY + 31, Theme.TEXT_FAINT);

		if (!lines.isEmpty()) {
			Theme.text(g, font, "ENCHANTMENTS & DETAILS", x + 8, detailsY + 7, Theme.TEXT_FAINT);
			int ly = detailsY + 19;
			for (Line l : lines) {
				Theme.text(g, font, l.text(), x + 8, ly, l.color());
				ly += 10;
			}
		}
		if (card.maxDamage() > 0) {
			int left = card.maxDamage() - card.damage();
			Theme.text(g, font, "Durability", x, barY, Theme.TEXT_FAINT);
			String v = left + " / " + card.maxDamage();
			Theme.text(g, font, v, x + inner - font.width(v), barY, Theme.TEXT_DIM);
			y += 22;
		}
		button(g, "close", "Close", x, y, inner, 20, Style.SECONDARY, true, this::onClose);
		g.disableScissor();
	}

	private static String cap(String s) {
		return s.isEmpty() ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1);
	}

	private static int durabilityColor(float d) {
		return d > 0.5f ? Theme.lerp(0xFFFFD24A, 0xFF4ADE80, (d - 0.5f) * 2f) : Theme.lerp(0xFFFF5A5A, 0xFFFFD24A, d * 2f);
	}
}
