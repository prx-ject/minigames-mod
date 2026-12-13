package dev.minigames;

import java.util.Locale;

import com.mojang.blaze3d.platform.InputConstants;

import dev.minigames.chat.ChatState;
import dev.minigames.chat.ItemCard;
import dev.minigames.chat.ItemShare;
import dev.minigames.ui.Theme;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenKeyboardEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.network.chat.TextColor;

/**
 * The "Server | Minigames" switch in Minecraft's own chat screen, and the mirror of Minigames chat
 * lines into Minecraft's chat. Built on Fabric's screen events only (no mixin into the chat screen),
 * so chat mods such as ChatHeads keep working: in Server mode nothing is changed at all.
 */
public final class ChatSwitch {
	/** Prefix color of mirrored lines; fixed, since Minecraft's chat is always on a dark background. */
	private static final int MG_COLOR = 0x9178FF;
	private static final int WIN_COLOR = 0xFFD24A;
	private static final String SERVER = "Server", MINIGAMES = "Gamblin Time";

	/** True while Enter sends to the Minigames chat. Starts from the setting, then sticks until switched. */
	private static boolean minigames;
	private static float anim;
	private static long lastFrame;
	private static long sentAt = -100_000;
	/** A left press on the pill: a release without moving switches, moving drags it to a new spot. */
	private static boolean pressing, dragging;
	private static double pressX, pressY, grabX, grabY;

	private ChatSwitch() {
	}

	public static void init() {
		minigames = MinigamesClient.config().chatStartMinigames;
		anim = minigames ? 1 : 0;
		ScreenEvents.AFTER_INIT.register((client, screen, w, h) -> {
			if (screen instanceof ChatScreen) hook(screen);
		});
	}

	public static boolean minigamesMode() {
		return minigames;
	}

	/** True right after I sent a line from Minecraft's chat (so it's mirrored back even with mirroring off). */
	public static boolean sentRecently() {
		return MinigamesClient.now() - sentAt < 8000;
	}

	private static void toggle() {
		minigames = !minigames;
		Sounds.click();
	}

	private static EditBox input(Screen screen) {
		for (GuiEventListener l : screen.children()) {
			if (l instanceof EditBox box) return box;
		}
		return null;
	}

	// ----- the pill -----

	/** {x, y, w, h, segW} of the pill, or null when it's hidden in Settings. */
	private static int[] pillRect(Screen screen) {
		MinigamesConfig cfg = MinigamesClient.config();
		if (!cfg.chatSwitchShown) return null;
		Font font = Minecraft.getInstance().font;
		int segW = Math.max(font.width(SERVER), font.width(MINIGAMES)) + 10;
		int w = segW * 2 + 4, h = 13;
		// the spot it was dragged to (x from the left, y from the bottom), kept on screen
		int x = cfg.chatSwitchX >= 0 ? cfg.chatSwitchX : 2;
		int y = cfg.chatSwitchY >= 0 ? screen.height - cfg.chatSwitchY - h : screen.height - 14 - h - 2;
		x = Math.max(0, Math.min(screen.width - w, x));
		y = Math.max(0, Math.min(screen.height - h, y));
		return new int[] {x, y, w, h, segW};
	}

	private static boolean inside(int[] r, double x, double y) {
		return r != null && x >= r[0] && x < r[0] + r[2] && y >= r[1] && y < r[1] + r[3];
	}

	private static void hook(Screen screen) {
		pressing = dragging = false;
		ScreenEvents.afterExtract(screen).register((s, g, mx, my, delta) -> draw(s, g, mx, my));
		ScreenMouseEvents.allowMouseClick(screen).register((s, event) -> {
			if (event.button() != InputConstants.MOUSE_BUTTON_LEFT) return true;
			int[] r = pillRect(s);
			if (inside(r, event.x(), event.y())) {
				pressing = true;
				dragging = false;
				pressX = event.x();
				pressY = event.y();
				grabX = event.x() - r[0];
				grabY = event.y() - r[1];
				return false;
			}
			return true;
		});
		ScreenMouseEvents.allowMouseRelease(screen).register((s, event) -> {
			if (event.button() != InputConstants.MOUSE_BUTTON_LEFT || !pressing) return true;
			pressing = false;
			if (dragging) {
				dragging = false;
				MinigamesClient.config().save(); // the new spot
			} else {
				toggle();
			}
			return false;
		});
		ScreenKeyboardEvents.allowKeyPress(screen).register((s, event) -> keyPressed(s, event));
	}

	private static void draw(Screen screen, GuiGraphicsExtractor raw, int mx, int my) {
		dev.minigames.mc.Gfx g = dev.minigames.mc.Gfx.of(raw);
		Font font = Minecraft.getInstance().font;
		long now = MinigamesClient.now();
		float dt = Math.min(0.1f, (now - lastFrame) / 1000f);
		lastFrame = now;
		anim = Theme.approach(anim, minigames ? 1 : 0, dt, 20f);
		int[] r = pillRect(screen);
		if (r != null && pressing) {
			// follow the mouse once it has moved a little
			if (!dragging && (Math.abs(mx - pressX) > 3 || Math.abs(my - pressY) > 3)) dragging = true;
			if (dragging) {
				MinigamesConfig cfg = MinigamesClient.config();
				int nx = (int) Math.round(Math.max(0, Math.min(screen.width - r[2], mx - grabX)));
				int ny = (int) Math.round(Math.max(0, Math.min(screen.height - r[3], my - grabY)));
				cfg.chatSwitchX = nx;
				cfg.chatSwitchY = screen.height - r[3] - ny;
				r = pillRect(screen);
			}
		}
		if (r == null) {
			if (minigames) drawInputEdge(g, screen);
			return;
		}
		int x = r[0], y = r[1], w = r[2], h = r[3], segW = r[4];
		boolean hov = dragging || mx >= x && mx < x + w && my >= y && my < y + h;

		Theme.beginBatch();
		Theme.card(g, x, y, w, h, h / 2, Theme.PANEL, hov ? Theme.EDGE_HOVER : Theme.SURFACE_EDGE);
		int knobX = Math.round(x + 2 + segW * anim);
		int knob = Theme.lerp(Theme.lerp(Theme.SURFACE_HOVER, Theme.TEXT_FAINT, 0.35f), Theme.ACCENT, anim);
		Theme.roundRect(g, knobX, y + 2, segW, h - 4, (h - 4) / 2, knob);
		Theme.endBatch(g);
		if (minigames) drawInputEdge(g, screen);
		int serverText = Theme.lerp(Theme.TEXT, Theme.TEXT_FAINT, anim);
		int mgText = Theme.lerp(Theme.TEXT_FAINT, Theme.ON_ACCENT, anim);
		Theme.textCentered(g, font, SERVER, x + 2 + segW / 2, y + 3, serverText);
		Theme.textCentered(g, font, MINIGAMES, x + 2 + segW + segW / 2, y + 3, mgText);
		if (hov && !dragging) {
			String tip = "Click or press Tab (empty box) to switch  ·  drag to move";
			int tx = Math.max(2, Math.min(screen.width - font.width(tip) - 2, x));
			Theme.text(g, font, tip, tx, y >= 12 ? y - 11 : y + h + 3, Theme.TEXT_DIM);
		}
	}

	/** A colored edge on the input box so it's obvious that Enter goes to Gamblin Time chat. */
	private static void drawInputEdge(dev.minigames.mc.Gfx g, Screen screen) {
		Theme.beginBatch();
		Theme.roundRect(g, 2, screen.height - 15, screen.width - 4, 1, 0, Theme.ACCENT);
		Theme.roundRect(g, 0, screen.height - 14, 2, 12, 0, Theme.ACCENT);
		Theme.endBatch(g);
	}

	// ----- keys -----

	/** Returns false to swallow the key. */
	private static boolean keyPressed(Screen screen, KeyEvent event) {
		EditBox input = input(screen);
		if (input == null) return true;
		String value = input.getValue();
		if (event.key() == InputConstants.KEY_TAB && value.isEmpty()) {
			toggle();
			return false;
		}
		if (!minigames || !event.isConfirmation()) return true;
		String t = value.trim();
		if (t.isEmpty()) return true;
		// commands still go to the server, except the ones the Minigames chat handles itself
		if (t.startsWith("/") && !relayCommand(t)) return true;

		Minecraft mc = Minecraft.getInstance();
		mc.gui.hud.getChat().addRecentChat(t);
		ChatState.Sent res = MinigamesClient.state().chat().sendFromMinecraft(t);
		switch (res) {
			case SENT -> {
				sentAt = MinigamesClient.now();
				input.setValue(""); // sent: don't leave it behind as Minecraft's saved chat draft
				mc.gui.setScreen(null);
			}
			case COMMAND -> {
				sentAt = MinigamesClient.now();
				input.setValue(""); // sent: don't leave it behind as Minecraft's saved chat draft
				mc.gui.setScreen(null);
			}
			case OFFLINE -> MinigamesClient.chat("Gamblin Time chat is offline: not sent (switch to Server to talk on the server)");
			case TOO_LONG -> MinigamesClient.chat("Too long for Gamblin Time chat (" + ChatState.MAX_LEN + " characters at most)");
			case NEEDS_NAME -> MinigamesClient.chat("Who to? Type /msg Name your message");
			default -> {
			}
		}
		return false;
	}

	/** /msg, /w and /mg are the Minigames chat's own commands while in Minigames mode. */
	static boolean relayCommand(String t) {
		String l = t.toLowerCase(Locale.ROOT);
		return l.equals("/mg") || l.startsWith("/mg ") || l.equals("/msg") || l.startsWith("/msg ") || l.equals("/w") || l.startsWith("/w ");
	}

	// ----- the mirror -----

	/** One Minigames chat line in Minecraft's chat: "[MG] Name: text", items and GIFs as hoverable labels. */
	public static void mirror(ChatState.Msg m, boolean mine) {
		Minecraft mc = Minecraft.getInstance();
		if (mc.player == null) return;
		MutableComponent line = Component.empty();
		line.append(Component.literal("[GT] ").withStyle(Style.EMPTY.withColor(TextColor.fromRgb(MG_COLOR))
				.withHoverEvent(new HoverEvent.ShowText(Component.literal("Gamblin Time chat  ·  switch with the pill in the chat box")))));
		if (m.win()) {
			line.append(Component.literal("\u2605 " + m.text()).withColor(WIN_COLOR));
			mc.gui.hud.getChat().addClientSystemMessage(line);
			return;
		}
		String who = m.dm() ? (mine ? "you → " + m.to() : m.from() + " → you") : m.from();
		int nameColor = (m.dm() && mine ? ChatState.nameColor(m.to()) : m.fromColor()) & 0xFFFFFF;
		if (!m.title().isEmpty() && !(m.dm() && mine)) line.append(Component.literal("[" + m.title() + "] ").withColor(0xE9C46A));
		line.append(Component.literal(who).withColor(nameColor));
		line.append(Component.literal(": "));
		boolean any = false;
		if (!m.text().isEmpty()) {
			line.append(Component.literal(m.text()));
			any = true;
		}
		if (m.item() != null) {
			ItemCard item = m.item();
			if (any) line.append(Component.literal(" "));
			MutableComponent tip = Component.empty();
			java.util.List<Component> lines = ItemShare.tooltip(item, true);
			for (int i = 0; i < lines.size(); i++) {
				if (i > 0) tip.append(Component.literal("\n"));
				tip.append(lines.get(i));
			}
			tip.append(Component.literal("\nClick to open").withColor(0x8FA8FF));
			// the insertion finds the card when it's clicked (ChatScreenMixin); the click event makes the label clickable
			line.append(Component.literal(item.label()).withStyle(Style.EMPTY.withColor(TextColor.fromRgb(ItemShare.vanillaRarity(item.rarity())))
					.withHoverEvent(new HoverEvent.ShowText(tip))
					.withClickEvent(new net.minecraft.network.chat.ClickEvent.CopyToClipboard(item.name()))
					.withInsertion(dev.minigames.chat.ItemLinks.register(item, m.from()))));
			any = true;
		}
		if (m.gif() != null) {
			if (any) line.append(Component.literal(" "));
			String title = m.gif().title().isEmpty() ? "GIF" : m.gif().title();
			line.append(Component.literal("[GIF: " + title + "]").withStyle(Style.EMPTY.withColor(TextColor.fromRgb(0x8FA8FF))
					.withHoverEvent(new HoverEvent.ShowText(Component.literal("Open the Gamblin Time Chat tab to watch it")))));
		}
		mc.gui.hud.getChat().addClientSystemMessage(line);
	}
}
