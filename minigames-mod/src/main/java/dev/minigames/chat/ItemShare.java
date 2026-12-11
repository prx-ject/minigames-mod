package dev.minigames.chat;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import dev.minigames.MinigamesClient;
import dev.minigames.mixin.AbstractContainerScreenAccessor;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.TooltipFlag;

/**
 * Item showcase: turns an ItemStack into a plain {@link ItemCard} and posts it to the Minigames
 * chat, rebuilds an icon for cards that arrive, and runs the /mg chat commands.
 */
public final class ItemShare {
	private static long lastShareAt = -10_000;
	private static final Map<String, ItemStack> ICONS = new HashMap<>();

	private ItemShare() {
	}

	/** The plain card for a stack, or null for an empty hand. */
	public static ItemCard card(ItemStack stack) {
		if (stack == null || stack.isEmpty()) return null;
		Minecraft mc = Minecraft.getInstance();
		Identifier key = BuiltInRegistries.ITEM.getKey(stack.getItem());
		List<String> lines = new ArrayList<>();
		try {
			Item.TooltipContext ctx = mc.level != null ? Item.TooltipContext.of(mc.level) : Item.TooltipContext.EMPTY;
			List<Component> tip = stack.getTooltipLines(ctx, mc.player, TooltipFlag.NORMAL);
			for (int i = 1; i < tip.size() && lines.size() < ItemCard.MAX_LINES; i++) { // line 0 is the name
				String s = tip.get(i).getString();
				if (!s.isBlank()) lines.add(s);
			}
		} catch (RuntimeException e) {
			MinigamesClient.LOGGER.debug("Minigames: couldn't read a tooltip", e);
		}
		int max = stack.isDamageableItem() ? stack.getMaxDamage() : 0;
		return ItemCard.of(key.toString(), stack.getHoverName().getString(), stack.getCount(), lines, max > 0 ? stack.getDamageValue() : 0, max,
				stack.getRarity().getSerializedName(), stack.hasFoil());
	}

	/**
	 * Posts a stack to the Minigames chat (to a player for a DM, or null for everyone). Returns null
	 * when it went out, otherwise why not.
	 */
	public static String share(ItemStack stack, String to, String text) {
		ItemCard card = card(stack);
		if (card == null) return "Hold an item (or hover one) to show it";
		long now = MinigamesClient.now();
		if (now - lastShareAt < 1000) return "One item per second";
		ChatState.Sent r = MinigamesClient.state().chat().sendItem(card, to, text);
		return switch (r) {
			case SENT -> {
				lastShareAt = now;
				yield null;
			}
			case OFFLINE -> "Gamblin Time chat is offline";
			case TOO_LONG -> "That message is too long";
			default -> "Couldn't share that item";
		};
	}

	/** Posts the item in the main hand. */
	public static String shareHeld(String to, String text) {
		Minecraft mc = Minecraft.getInstance();
		if (mc.player == null) return "Join a world to show an item";
		return share(mc.player.getMainHandItem(), to, text);
	}

	/**
	 * "Show item in Minigames chat" pressed while a screen is open: the hovered slot's item in an
	 * inventory or container, otherwise the main hand item. Returns true if the key was used.
	 */
	public static boolean onScreenKey(Screen screen) {
		// typing into a search box (creative, recipe book, anvil...): leave the key alone
		for (var l : screen.children()) {
			if (l instanceof EditBox box && box.isFocused() && box.isVisible()) return false;
		}
		ItemStack stack = ItemStack.EMPTY;
		if (screen instanceof AbstractContainerScreen<?> acs) {
			Slot slot = ((AbstractContainerScreenAccessor) acs).minigames$hoveredSlot();
			if (slot != null && slot.hasItem()) stack = slot.getItem();
		}
		Minecraft mc = Minecraft.getInstance();
		if (stack.isEmpty() && mc.player != null) stack = mc.player.getMainHandItem();
		report(share(stack, null, null), stack);
		return true;
	}

	/** Key pressed with no screen open: the main hand item. */
	/** "/show [message]" typed in Minecraft's chat: the main hand item, with an optional message. */
	public static void showCommand(String text) {
		Minecraft mc = Minecraft.getInstance();
		ItemStack stack = mc.player == null ? ItemStack.EMPTY : mc.player.getMainHandItem();
		report(share(stack, null, text == null || text.isBlank() ? null : text.trim()), stack);
	}

	public static void onKey() {
		Minecraft mc = Minecraft.getInstance();
		ItemStack stack = mc.player == null ? ItemStack.EMPTY : mc.player.getMainHandItem();
		report(share(stack, null, null), stack);
	}

	private static void report(String error, ItemStack stack) {
		if (error != null) {
			MinigamesClient.chat(error);
		} else if (!MinigamesClient.config().mirrorChat) {
			MinigamesClient.chat("Showed " + stack.getHoverName().getString() + " in Gamblin Time chat");
		}
	}

	// ----- /mg commands -----

	/** True for "/mg", "/mg ...", "/show" or "/show ...". */
	public static boolean isMgCommand(String raw) {
		String t = raw.stripLeading().toLowerCase(Locale.ROOT);
		return t.equals("/mg") || t.startsWith("/mg ") || t.equals("/show") || t.startsWith("/show ");
	}

	/**
	 * Runs "/mg item [message]" (shows the held item, with an optional message), "/mg chat" (opens
	 * the Chat tab) or "/mg help". Returns a line to show, or null when there's nothing to say.
	 */
	public static String runMg(String raw, String to) {
		String lead = raw.stripLeading();
		if (lead.toLowerCase(Locale.ROOT).startsWith("/show")) {
			String msg = lead.substring(5).trim();
			return shareHeld(to, msg.isEmpty() ? null : msg);
		}
		String rest = lead.substring(3).trim();
		int sp = rest.indexOf(' ');
		String sub = (sp < 0 ? rest : rest.substring(0, sp)).toLowerCase(Locale.ROOT);
		String arg = sp < 0 ? "" : rest.substring(sp + 1).trim();
		switch (sub) {
			case "item", "show", "hand" -> {
				return shareHeld(to, arg.isEmpty() ? null : arg);
			}
			case "chat", "open" -> {
				Minecraft mc = Minecraft.getInstance();
				MinigamesClient.runLater(0, () -> mc.gui.setScreen(dev.minigames.ui.MenuScreen.chat()));
				return null;
			}
			default -> {
				return "/show [message]: show your held item  ·  /mg chat: open Gamblin Time chat  ·  /msg Name text: DM";
			}
		}
	}

	// ----- showing cards -----

	/**
	 * An icon stack for a card (with the enchantment glint when it had one); barrier if the id is unknown
	 * here; empty before any world has loaded.
	 */
	public static ItemStack icon(ItemCard card) {
		String key = card.id() + (card.glint() ? "#g" : "");
		ItemStack s = ICONS.get(key);
		if (s == null) {
			Identifier id = Identifier.tryParse(card.id());
			Item item = id != null && BuiltInRegistries.ITEM.containsKey(id) ? BuiltInRegistries.ITEM.getValue(id) : Items.BARRIER;
			try {
				s = new ItemStack(item);
			} catch (RuntimeException e) {
				// 26.3 binds item components only once a world loads: on the title screen there's no icon yet
				return ItemStack.EMPTY;
			}
			if (card.glint()) s.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
			if (ICONS.size() > 256) ICONS.clear();
			ICONS.put(key, s);
		}
		return s;
	}

	/** Tooltip lines for a card: the name in its rarity color, then the plain lines. */
	public static List<Component> tooltip(ItemCard card, boolean forVanillaChat) {
		List<Component> out = new ArrayList<>();
		out.add(Component.literal(card.name() + (card.count() > 1 ? " x" + card.count() : ""))
				.withColor(forVanillaChat ? vanillaRarity(card.rarity()) : dev.minigames.ui.Theme.rarity(card.rarity()) & 0xFFFFFF));
		for (String l : card.lines()) out.add(Component.literal(l).withColor(0xA8A8A8));
		if (card.maxDamage() > 0) out.add(Component.literal("Durability: " + (card.maxDamage() - card.damage()) + " / " + card.maxDamage()).withColor(0xA8A8A8));
		return out;
	}

	/** Minecraft's own rarity colors (for the dark vanilla chat background). */
	public static int vanillaRarity(String r) {
		return switch (r) {
			case "uncommon" -> 0xFFFF55;
			case "rare" -> 0x55FFFF;
			case "epic" -> 0xFF55FF;
			default -> 0xFFFFFF;
		};
	}
}
