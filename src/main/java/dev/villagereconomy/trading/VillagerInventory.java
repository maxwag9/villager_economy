package dev.villagereconomy.trading;

import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.registry.VillagerInteractionRegistries;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

public final class VillagerInventory {
    private VillagerInventory() {
    }

    @SuppressWarnings("deprecation")
    public static void initialize() {
        for (Item item : BuiltInRegistries.ITEM) {
            VillagerInteractionRegistries.registerGatherableItem(item);
        }

        ServerLivingEntityEvents.AFTER_DEATH.register(
                VillagerInventory::dropInventory
        );
    }

    private static void dropInventory(
            LivingEntity entity,
            DamageSource damageSource
    ) {
        if (!(entity instanceof Villager villager)) {
            return;
        }

        if (!(villager.level() instanceof ServerLevel level)) {
            return;
        }

        var inventory = villager.getInventory();

        for (int slot = 0; slot < inventory.getContainerSize(); slot++) {
            ItemStack stack = inventory.getItem(slot);

            if (stack.isEmpty()) {
                continue;
            }

            villager.spawnAtLocation(level, stack.copy());
            inventory.setItem(slot, ItemStack.EMPTY);
        }
    }
}