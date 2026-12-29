package dev.villagereconomy.trading;

import com.mojang.serialization.Codec;
import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry;
import net.fabricmc.fabric.api.attachment.v1.AttachmentType;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;

public final class VillagerPickupProtection {
    private static final String ROOT_KEY = "villager_economy";
    private static final String EXPIRES_AT_KEY = "ignore_villager_pickup_until";

    private static final long PROTECTION_DURATION = 12_000L;

    private static final AttachmentType<Long> PROTECTED_UNTIL =
            AttachmentRegistry.createPersistent(
                    Identifier.fromNamespaceAndPath(
                            "villager_economy",
                            "villager_pickup_protection"
                    ),
                    Codec.LONG
            );

    private VillagerPickupProtection() {
    }

    public static void initialize() {
        ServerEntityEvents.ENTITY_LOAD.register((entity, level) -> {
            if (entity instanceof ItemEntity itemEntity) {
                removeLegacyMarker(itemEntity);
            }
        });
    }

    public static void mark(ItemEntity entity, ServerLevel level) {
        entity.setAttached(
                PROTECTED_UNTIL,
                level.getGameTime() + PROTECTION_DURATION
        );
    }

    public static boolean isProtected(
            ItemEntity entity,
            ServerLevel level
    ) {
        Long expiresAt = entity.getAttached(PROTECTED_UNTIL);

        if (expiresAt == null) {
            return false;
        }

        if (level.getGameTime() < expiresAt) {
            return true;
        }

        entity.removeAttached(PROTECTED_UNTIL);
        return false;
    }

    public static void merge(
            ItemEntity target,
            ItemEntity source,
            ServerLevel level
    ) {
        Long targetExpiry = target.getAttached(PROTECTED_UNTIL);
        Long sourceExpiry = source.getAttached(PROTECTED_UNTIL);

        long expiresAt = Math.max(
                targetExpiry == null ? Long.MIN_VALUE : targetExpiry,
                sourceExpiry == null ? Long.MIN_VALUE : sourceExpiry
        );

        if (expiresAt > level.getGameTime()) {
            target.setAttached(PROTECTED_UNTIL, expiresAt);
        } else {
            target.removeAttached(PROTECTED_UNTIL);
        }
    }

    private static void removeLegacyMarker(ItemEntity entity) {
        ItemStack stack = entity.getItem();

        CustomData customData = stack.getOrDefault(
                DataComponents.CUSTOM_DATA,
                CustomData.EMPTY
        );

        CompoundTag root = customData.copyTag();
        CompoundTag modData = root.getCompoundOrEmpty(ROOT_KEY);

        if (!modData.contains(EXPIRES_AT_KEY)) {
            return;
        }

        modData.remove(EXPIRES_AT_KEY);

        if (modData.isEmpty()) {
            root.remove(ROOT_KEY);
        } else {
            root.put(ROOT_KEY, modData);
        }

        if (root.isEmpty()) {
            stack.remove(DataComponents.CUSTOM_DATA);
        } else {
            CustomData.set(DataComponents.CUSTOM_DATA, stack, root);
        }

        entity.setItem(stack);
    }
}