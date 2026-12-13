package dev.minigames.mc;

import dev.minigames.ChatSwitch;
import dev.minigames.MinigamesClient;
import dev.minigames.chat.ItemShare;
import dev.minigames.ui.NoticeHud;
import dev.minigames.ui.Overlay;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenKeyboardEvents;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.resources.Identifier;

/** Fabric (26.3) entry point: registers key binds, HUD elements and events, then hands over to {@link MinigamesClient}. */
public final class Entry implements ClientModInitializer {
	private static Identifier id(String path) {
		return Identifier.fromNamespaceAndPath(MinigamesClient.MOD_ID, path);
	}

	@Override
	public void onInitializeClient() {
		MinigamesClient.init();
		Keys.register();

		HudElementRegistry.addLast(id("pinned"), (g, delta) -> Overlay.render(Gfx.of(g)));
		HudElementRegistry.addLast(id("notices"), (g, delta) -> NoticeHud.render(Gfx.of(g)));
		HudElementRegistry.addLast(id("gifs"), (g, delta) -> dev.minigames.ui.GifHud.render(Gfx.of(g)));
		ChatSwitch.init();
		// "/show [message]": show the held item in Minigames chat (a client command, so it works in any chat mode)
		net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) -> dispatcher.register(
				net.fabricmc.fabric.api.client.command.v2.ClientCommands.literal("show")
						.executes(ctx -> {
							ItemShare.showCommand(null);
							return 1;
						})
						.then(net.fabricmc.fabric.api.client.command.v2.ClientCommands
								.argument("message", com.mojang.brigadier.arguments.StringArgumentType.greedyString())
								.executes(ctx -> {
									ItemShare.showCommand(com.mojang.brigadier.arguments.StringArgumentType.getString(ctx, "message"));
									return 1;
								}))));
		// "/gtschematics": opens the shared schematics screen (only does anything useful with Litematica)
		net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) -> dispatcher.register(
				net.fabricmc.fabric.api.client.command.v2.ClientCommands.literal("gtschematics")
						.executes(ctx -> {
							dev.minigames.MinigamesClient.runLater(0, () -> Mc.setScreen(new dev.minigames.ui.SchematicsScreen()));
							return 1;
						})));
		// "/gtdnd": Do Not Disturb on or off
		net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) -> dispatcher.register(
				net.fabricmc.fabric.api.client.command.v2.ClientCommands.literal("gtdnd")
						.executes(ctx -> {
							dev.minigames.MinigamesConfig cfg = dev.minigames.MinigamesClient.config();
							cfg.doNotDisturb = !cfg.doNotDisturb;
							cfg.save();
							dev.minigames.MinigamesClient.chat(cfg.doNotDisturb
									? "Do Not Disturb is on: no pop-ups or invite and chat sounds. /gtdnd turns it off."
									: "Do Not Disturb is off.");
							return 1;
						})));
		// "/mgadmin [login KEY | logout]": only there once this computer has an admin key (the first sign-in is typed in the Chat tab)
		net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) -> {
			if (!adminKnown()) return; // hidden from everyone who isn't an admin
			dispatcher.register(
				net.fabricmc.fabric.api.client.command.v2.ClientCommands.literal("mgadmin")
						.executes(ctx -> {
							dev.minigames.MinigamesClient.state().admin().command("");
							return 1;
						})
						.then(net.fabricmc.fabric.api.client.command.v2.ClientCommands
								.argument("args", com.mojang.brigadier.arguments.StringArgumentType.greedyString())
								.executes(ctx -> {
									dev.minigames.MinigamesClient.state().admin().command(com.mojang.brigadier.arguments.StringArgumentType.getString(ctx, "args"));
									return 1;
								})));
		});
		// the show-item key in inventories and containers (key binds don't fire while a screen is open)
		ScreenEvents.AFTER_INIT.register((client, screen, w, h) -> {
			if (!(screen instanceof AbstractContainerScreen<?>)) return;
			ScreenKeyboardEvents.allowKeyPress(screen).register((s, event) -> !Keys.showItemMatches(event) || !ItemShare.onScreenKey(s));
		});

		ClientLifecycleEvents.CLIENT_STARTED.register(client -> {
			Keys.fixBrokenBindings();
			MinigamesClient.onStarted();
		});
		ClientLifecycleEvents.CLIENT_STOPPING.register(client -> MinigamesClient.onStopping());

		ClientTickEvents.END_CLIENT_TICK.register(client -> {
			MinigamesClient.tick();
			while (Keys.open.consumeClick()) MinigamesClient.onOpenKey();
			while (Keys.chat.consumeClick()) MinigamesClient.onChatKey();
			while (Keys.focus.consumeClick()) MinigamesClient.onFocusKey();
			while (Keys.showItem.consumeClick()) MinigamesClient.onShowItemKey();
			while (Keys.james.consumeClick()) MinigamesClient.toggleJames(false);
			while (Keys.jamesWorse.consumeClick()) MinigamesClient.toggleJames(true);
		});
	}

	private static boolean adminKnown() {
		dev.minigames.MinigamesConfig cfg = dev.minigames.MinigamesClient.config();
		return cfg != null && cfg.adminKey != null && !cfg.adminKey.isEmpty();
	}
}
