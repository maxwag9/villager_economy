package dev.villagereconomy.mixin;

import dev.villagereconomy.trading.VillagerHunger;
import dev.villagereconomy.trading.VillagerPickupProtection;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Villager.class)
public abstract class VillagerPickupMixin {

    @Inject(
            method = "wantsToPickUp",
            at = @At("HEAD"),
            cancellable = true
    )
    private void villagerEconomy$pickupRules(
            ServerLevel level,
            ItemStack stack,
            CallbackInfoReturnable<Boolean> cir
    ) {
        Villager villager = (Villager) (Object) this;

        if (VillagerHunger.shouldRejectPickup(villager, stack)) {
            cir.setReturnValue(false);
        }
    }

    @Inject(
            method = "pickUpItem",
            at = @At("HEAD"),
            cancellable = true
    )
    private void villagerEconomy$preventProtectedPickup(
            ServerLevel level,
            ItemEntity entity,
            CallbackInfo ci
    ) {
        if (VillagerPickupProtection.isProtected(entity, level)) {
            ci.cancel();
        }
    }
}