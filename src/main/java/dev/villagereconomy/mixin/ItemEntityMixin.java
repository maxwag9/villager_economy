package dev.villagereconomy.mixin;

import dev.villagereconomy.trading.VillagerPickupProtection;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ItemEntity.class)
public abstract class ItemEntityMixin {

    @Inject(
            method = "merge(Lnet/minecraft/world/entity/item/ItemEntity;Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/entity/item/ItemEntity;Lnet/minecraft/world/item/ItemStack;)V",
            at = @At("HEAD")
    )
    private static void villagerEconomy$mergePickupProtection(
            ItemEntity target,
            ItemStack targetStack,
            ItemEntity source,
            ItemStack sourceStack,
            CallbackInfo ci
    ) {
        if (target.level() instanceof ServerLevel level) {
            VillagerPickupProtection.merge(target, source, level);
        }
    }
}