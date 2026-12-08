package dev.minigames.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

import net.minecraft.client.Minecraft;

/** Reaches Minecraft's private attack/use methods, so clicks outside a game panel can swing or use the held item. */
@Mixin(Minecraft.class)
public interface MinecraftAccessor {
	@Invoker("startAttack")
	boolean minigames$startAttack();

	@Invoker("continueAttack")
	void minigames$continueAttack(boolean leftClick);

	@Invoker("startUseItem")
	void minigames$startUseItem();

	/** Ticks until the next attack is allowed; Minecraft sets it to 10000 every tick while a screen is open. */
	@Accessor("missTime")
	void minigames$setMissTime(int ticks);

	/** Ticks until the next use is allowed (startUseItem sets it to 4). */
	@Accessor("rightClickDelay")
	int minigames$getRightClickDelay();
}
