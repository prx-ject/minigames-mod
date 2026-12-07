package dev.minigames;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.mojang.blaze3d.platform.InputConstants;

import dev.minigames.net.RelayConnection;
import dev.minigames.ui.MenuScreen;
import dev.minigames.ui.NoticeHud;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.User;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.network.chat.TextColor;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvents;

/** Client entry point. The mod never talks to the Minecraft server, only to the relay. */
public final class MinigamesClient implements ClientModInitializer {
	public static final String MOD_ID = "minigames";
	public static final Logger LOGGER = LoggerFactory.getLogger("Minigames");

	private static MinigamesConfig config;
	private static final RelayConnection CONNECTION = new RelayConnection();
	private static final MinigamesState STATE = new MinigamesState();
	private static KeyMapping openKey;
	private static KeyMapping focusKey;
	private static KeyMapping jamesKey;
	private static KeyMapping jamesWorseKey;
	private static KeyMapping chatKey;

	public static Identifier id(String path) {
		return Identifier.fromNamespaceAndPath(MOD_ID, path);
	}

	@Override
	public void onInitializeClient() {
		config = MinigamesConfig.load();
		Stats.load();
		dev.minigames.game.WordweaveDictionary.preload();

		KeyMapping.Category category = KeyMapping.Category.register(id("main"));
		openKey = KeyMappingHelper.registerKeyMapping(new KeyMapping(
				"key.minigames.open", InputConstants.Type.KEYBOARD, InputConstants.KEY_G, category));
		focusKey = KeyMappingHelper.registerKeyMapping(new KeyMapping(
				"key.minigames.focus", InputConstants.Type.KEYBOARD, InputConstants.KEY_LALT, category));
		// "Open Minigames chat": unbound until the player picks a key (InputConstants.UNKNOWN, never -1)
		chatKey = KeyMappingHelper.registerKeyMapping(new KeyMapping(
				"key.minigames.chat", InputConstants.UNKNOWN.getType(), InputConstants.UNKNOWN.getValue(), category));
		// James Mode toggles get their own section in Controls, unbound until the player picks a key.
		// Unbound must be InputConstants.UNKNOWN: a raw -1 crashes 26.3 on world join (KeyMapping.setAll
		// reads the key-state buffer at index -1).
		KeyMapping.Category james = KeyMapping.Category.register(id("james"));
		InputConstants.Key none = InputConstants.UNKNOWN;
		jamesKey = KeyMappingHelper.registerKeyMapping(new KeyMapping(
				"key.minigames.james", none.getType(), none.getValue(), james));
		jamesWorseKey = KeyMappingHelper.registerKeyMapping(new KeyMapping(
				"key.minigames.james_worse", none.getType(), none.getValue(), james));

		HudElementRegistry.addLast(id("pinned"), dev.minigames.ui.Overlay::render);
		HudElementRegistry.addLast(id("notices"), NoticeHud::render);

		ClientLifecycleEvents.CLIENT_STARTED.register(client -> {
			// 1.14.0 registered these at key code -1, which options.txt may have kept: put them back to unbound
			for (KeyMapping km : new KeyMapping[] {jamesKey, jamesWorseKey}) {
				InputConstants.Key k = KeyMappingHelper.getBoundKeyOf(km);
				if (k != null && k != InputConstants.UNKNOWN && k.getType() == InputConstants.Type.KEYBOARD && k.getValue() < 0) {
					km.setKey(InputConstants.UNKNOWN);
				}
			}
			reconnect();
			Updater.onStarted();
		});
		ClientLifecycleEvents.CLIENT_STOPPING.register(client -> {
			JamesTime.onQuit();
			CONNECTION.stop();
		});

		ClientTickEvents.END_CLIENT_TICK.register(client -> {
			CONNECTION.drain();
			runDue();
			STATE.tick();
			JamesTime.tick(client);
			dev.minigames.ai.Bots.tick();
			BackgroundInput.tick(client);
			dev.minigames.ui.Overlay.tick(client);
			Updater.tick(client);
			while (openKey.consumeClick()) {
				if (client.gui.screen() == null) client.gui.setScreen(new MenuScreen());
			}
			while (chatKey.consumeClick()) {
				if (client.gui.screen() == null) client.gui.setScreen(MenuScreen.chat());
			}
			while (focusKey.consumeClick()) {
				if (client.gui.screen() == null) dev.minigames.ui.Overlay.focus();
			}
			while (jamesKey.consumeClick()) toggleJames(false);
			while (jamesWorseKey.consumeClick()) toggleJames(true);
		});
	}

	/** Connects (or reconnects) using the current config. */
	public static void reconnect() {
		User user = Minecraft.getInstance().getUser();
		CONNECTION.start(config.host(), config.port(), config.key, user.getName(), String.valueOf(user.getProfileId()));
	}

	public static MinigamesConfig config() {
		return config;
	}

	public static RelayConnection connection() {
		return CONNECTION;
	}

	public static MinigamesState state() {
		return STATE;
	}

	private record Later(long at, long seq, Runnable task) {
	}

	private static final java.util.List<Later> LATER = new java.util.ArrayList<>();
	private static final java.util.Queue<Runnable> FROM_WORKERS = new java.util.concurrent.ConcurrentLinkedQueue<>();
	private static long laterSeq;

	/** Runs a task on the game thread after a delay (0 = next tick). Tasks due together run in the order they were added. */
	public static void runLater(long delayMs, Runnable task) {
		LATER.add(new Later(now() + Math.max(0, delayMs), laterSeq++, task));
	}

	/** Hands a task from a background thread to the game thread. */
	public static void onGameThread(Runnable task) {
		FROM_WORKERS.add(task);
	}

	private static void runDue() {
		Runnable r;
		while ((r = FROM_WORKERS.poll()) != null) r.run();
		if (LATER.isEmpty()) return;
		long t = now();
		java.util.List<Later> due = new java.util.ArrayList<>();
		LATER.removeIf(l -> {
			if (l.at() <= t) {
				due.add(l);
				return true;
			}
			return false;
		});
		due.sort(java.util.Comparator.comparingLong(Later::at).thenComparingLong(Later::seq));
		for (Later l : due) {
			try {
				l.task().run();
			} catch (Exception e) {
				LOGGER.error("Minigames: error in a scheduled task", e);
			}
		}
	}

	/** Milliseconds from a steady clock, for animations and timeouts. */
	public static long now() {
		return System.nanoTime() / 1_000_000L;
	}

	public static String openKeyName() {
		return openKey == null ? "G" : openKey.getTranslatedKeyMessage().getString();
	}

	/** "press K" for the chat key when it's bound, otherwise the menu key. */
	public static String chatKeyHint() {
		if (chatKey != null && !chatKey.isUnbound()) return "press " + chatKey.getTranslatedKeyMessage().getString();
		return "press " + openKeyName();
	}

	public static KeyMapping focusKey() {
		return focusKey;
	}

	public static String focusKeyName() {
		return focusKey == null ? "Left Alt" : focusKey.getTranslatedKeyMessage().getString();
	}

	/** Key bind toggle for James Mode or James Mode but WORSE. The two are either/or, as in Settings. */
	private static void toggleJames(boolean worse) {
		if (config == null) return;
		boolean on;
		if (worse) {
			config.jamesWorse = !config.jamesWorse;
			if (config.jamesWorse) config.jamesMode = false;
			on = config.jamesWorse;
		} else {
			config.jamesMode = !config.jamesMode;
			if (config.jamesMode) config.jamesWorse = false;
			on = config.jamesMode;
		}
		config.save();
		chat((worse ? "James Mode but WORSE " : "James Mode ") + (on ? "on" : "off"));
	}

	public static void chat(String text) {
		Minecraft mc = Minecraft.getInstance();
		if (mc.player == null) return;
		Component prefix = Component.literal("[Minigames] ").withStyle(Style.EMPTY.withColor(TextColor.fromRgb(0x9178FF)));
		mc.gui.hud.getChat().addClientSystemMessage(Component.empty().append(prefix).append(Component.literal(text)));
	}

	/** A relay chat line in Minecraft's chat: "[Minigames] Name: text". */
	public static void chatFrom(String name, String text) {
		Minecraft mc = Minecraft.getInstance();
		if (mc.player == null) return;
		Component prefix = Component.literal("[Minigames] ").withStyle(Style.EMPTY.withColor(TextColor.fromRgb(0x9178FF)));
		Component who = Component.literal(name + ": ").withStyle(Style.EMPTY.withColor(TextColor.fromRgb(dev.minigames.chat.ChatState.nameColor(name) & 0xFFFFFF)));
		mc.gui.hud.getChat().addClientSystemMessage(Component.empty().append(prefix).append(who).append(Component.literal(text)));
	}

	public static void playSound(boolean important) {
		Minecraft mc = Minecraft.getInstance();
		if (important) {
			mc.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.EXPERIENCE_ORB_PICKUP, 1.4F));
		} else {
			mc.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK.value(), 1.6F, 0.4F));
		}
	}

	public static void click() {
		Minecraft.getInstance().getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 1.0F));
	}
}
