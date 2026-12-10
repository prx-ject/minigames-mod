package dev.minigames.mc;

import dev.minigames.ChatSwitch;
import dev.minigames.MinigamesClient;
import dev.minigames.MinigamesConfig;
import dev.minigames.chat.ItemShare;
import dev.minigames.ui.NoticeHud;
import dev.minigames.ui.Overlay;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.player.Input;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.MovementInputUpdateEvent;
import net.minecraftforge.client.event.RegisterGuiOverlaysEvent;
import net.minecraftforge.client.event.ScreenEvent;
import net.minecraftforge.client.event.ViewportEvent;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.GameShuttingDownEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.fml.IExtensionPoint;
import net.minecraftforge.fml.ModLoadingContext;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;
import net.minecraftforge.fml.loading.FMLEnvironment;
import net.minecraftforge.network.NetworkConstants;

/**
 * Forge (1.20.1) entry point: registers key binds, HUD overlays and events, then hands over to
 * {@link MinigamesClient}. The mod is client-side only; servers never need it.
 */
@Mod(MinigamesClient.MOD_ID)
public final class Entry {
	private boolean started;

	public Entry() {
		// client-only: a server (or a client joining one) doesn't need to have it
		ModLoadingContext.get().registerExtensionPoint(IExtensionPoint.DisplayTest.class,
				() -> new IExtensionPoint.DisplayTest(() -> NetworkConstants.IGNORESERVERONLY, (remote, fromServer) -> true));
		if (FMLEnvironment.dist != Dist.CLIENT) return;

		MinigamesClient.init();
		ChatSwitch.init();

		IEventBus modBus = FMLJavaModLoadingContext.get().getModEventBus();
		modBus.addListener(Keys::register);
		modBus.addListener((RegisterGuiOverlaysEvent e) -> {
			e.registerAboveAll("pinned", (gui, g, partialTick, w, h) -> Overlay.render(Gfx.of(g)));
			e.registerAboveAll("notices", (gui, g, partialTick, w, h) -> NoticeHud.render(Gfx.of(g)));
		});

		IEventBus bus = MinecraftForge.EVENT_BUS;
		bus.addListener(this::tick);
		bus.addListener((GameShuttingDownEvent e) -> MinigamesClient.onStopping());
		// "/show [message]": show the held item in Minigames chat (a client command, so it works in any chat mode)
		bus.addListener((net.minecraftforge.client.event.RegisterClientCommandsEvent e) -> e.getDispatcher().register(
				net.minecraft.commands.Commands.literal("show")
						.executes(ctx -> {
							ItemShare.showCommand(null);
							return 1;
						})
						.then(net.minecraft.commands.Commands.argument("message", com.mojang.brigadier.arguments.StringArgumentType.greedyString())
								.executes(ctx -> {
									ItemShare.showCommand(com.mojang.brigadier.arguments.StringArgumentType.getString(ctx, "message"));
									return 1;
								}))));
		// "/mgadmin [login KEY | logout]": only there once this computer has an admin key (the first sign-in is typed in the Chat tab)
		bus.addListener((net.minecraftforge.client.event.RegisterClientCommandsEvent e) -> {
			if (!adminKnown()) return; // hidden from everyone who isn't an admin
			e.getDispatcher().register(
				net.minecraft.commands.Commands.literal("mgadmin")
						.executes(ctx -> {
							dev.minigames.MinigamesClient.state().admin().command("");
							return 1;
						})
						.then(net.minecraft.commands.Commands.argument("args", com.mojang.brigadier.arguments.StringArgumentType.greedyString())
								.executes(ctx -> {
									dev.minigames.MinigamesClient.state().admin().command(com.mojang.brigadier.arguments.StringArgumentType.getString(ctx, "args"));
									return 1;
								}))));
		});
		// the show-item key in inventories and containers (key binds don't fire while a screen is open)
		bus.addListener((ScreenEvent.KeyPressed.Pre e) -> {
			if (e.getScreen() instanceof AbstractContainerScreen<?> && Keys.showItemMatches(e.getKeyCode(), e.getScanCode())
					&& ItemShare.onScreenKey(e.getScreen())) {
				e.setCanceled(true);
			}
		});
		// James Mode: roll the world view upside down (the HUD stays upright)
		bus.addListener((ViewportEvent.ComputeCameraAngles e) -> {
			if (MinigamesConfig.james()) e.setRoll(e.getRoll() + 180f);
		});
		bus.addListener(Entry::jamesMove);
	}

	private void tick(TickEvent.ClientTickEvent e) {
		if (e.phase != TickEvent.Phase.END) return;
		if (!started) {
			started = true;
			MinigamesClient.onStarted();
		}
		MinigamesClient.tick();
		while (Keys.open.consumeClick()) MinigamesClient.onOpenKey();
		while (Keys.chat.consumeClick()) MinigamesClient.onChatKey();
		while (Keys.focus.consumeClick()) MinigamesClient.onFocusKey();
		while (Keys.showItem.consumeClick()) MinigamesClient.onShowItemKey();
		while (Keys.james.consumeClick()) MinigamesClient.toggleJames(false);
		while (Keys.jamesWorse.consumeClick()) MinigamesClient.toggleJames(true);
	}

	/**
	 * With the view rolled upside down, raw strafing looks mirrored on screen. James Mode swaps A/D
	 * back so it feels normal; James Mode but WORSE leaves A/D raw and swaps W/S on top.
	 */
	private static void jamesMove(MovementInputUpdateEvent e) {
		boolean fixStrafe = MinigamesConfig.jamesMouseFix();
		boolean swapForward = MinigamesConfig.jamesControls();
		if (!fixStrafe && !swapForward) return;
		Input in = e.getInput();
		if (swapForward) {
			boolean t = in.up;
			in.up = in.down;
			in.down = t;
			in.forwardImpulse = -in.forwardImpulse;
		}
		if (fixStrafe) {
			boolean t = in.left;
			in.left = in.right;
			in.right = t;
			in.leftImpulse = -in.leftImpulse;
		}
	}

	private static boolean adminKnown() {
		dev.minigames.MinigamesConfig cfg = dev.minigames.MinigamesClient.config();
		return cfg != null && cfg.adminKey != null && !cfg.adminKey.isEmpty();
	}
}
