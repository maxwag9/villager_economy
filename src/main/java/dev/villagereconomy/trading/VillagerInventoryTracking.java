package dev.villagereconomy.trading;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry;
import net.fabricmc.fabric.api.attachment.v1.AttachmentType;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.List;

public final class VillagerInventoryTracking {
    private static final Codec<SlotData> SLOT_CODEC =
            RecordCodecBuilder.create(instance -> instance.group(
                    ItemStack.CODEC.fieldOf("item")
                            .forGetter(SlotData::item),
                    Codec.INT.fieldOf("count")
                            .forGetter(SlotData::count),
                    Codec.LONG.fieldOf("first_picked_up")
                            .forGetter(SlotData::firstPickedUp),
                    Codec.LONG.fieldOf("last_updated")
                            .forGetter(SlotData::lastUpdated)
            ).apply(instance, SlotData::new));

    private static final AttachmentType<List<SlotData>> INVENTORY_DATA =
            AttachmentRegistry.createPersistent(
                    Identifier.fromNamespaceAndPath(
                            "villager_economy",
                            "inventory_timestamps"
                    ),
                    SLOT_CODEC.listOf()
            );

    private VillagerInventoryTracking() {
    }

    public static void update(Villager villager, long gameTime) {
        var inventory = villager.getInventory();
        List<SlotData> previous = villager.getAttached(INVENTORY_DATA);

        if (previous == null
                || previous.size() != inventory.getContainerSize()) {
            List<SlotData> initialized = new ArrayList<>(
                    inventory.getContainerSize()
            );

            for (int slot = 0;
                 slot < inventory.getContainerSize();
                 slot++) {
                ItemStack stack = inventory.getItem(slot);

                initialized.add(
                        stack.isEmpty()
                                ? emptySlot()
                                : newSlot(stack, gameTime)
                );
            }

            villager.setAttached(
                    INVENTORY_DATA,
                    List.copyOf(initialized)
            );

            return;
        }

        List<SlotData> updated = new ArrayList<>(previous.size());
        boolean changed = false;

        for (int slot = 0; slot < inventory.getContainerSize(); slot++) {
            ItemStack current = inventory.getItem(slot);
            SlotData old = previous.get(slot);

            if (current.isEmpty()) {
                if (old.item().isEmpty()) {
                    updated.add(old);
                } else {
                    updated.add(emptySlot());
                    changed = true;
                }

                continue;
            }

            if (old.item().isEmpty()
                    || !ItemStack.isSameItemSameComponents(
                    old.item(),
                    current
            )) {
                updated.add(newSlot(current, gameTime));
                changed = true;
                continue;
            }

            if (old.count() != current.getCount()) {
                updated.add(
                        new SlotData(
                                old.item(),
                                current.getCount(),
                                old.firstPickedUp(),
                                gameTime
                        )
                );

                changed = true;
                continue;
            }

            updated.add(old);
        }

        if (changed) {
            villager.setAttached(
                    INVENTORY_DATA,
                    List.copyOf(updated)
            );
        }
    }

    public static long getFirstPickedUpTick(
            Villager villager,
            int slot
    ) {
        SlotData data = getSlotData(villager, slot);

        return data == null || data.item().isEmpty()
                ? -1L
                : data.firstPickedUp();
    }

    public static long getLastUpdatedTick(
            Villager villager,
            int slot
    ) {
        SlotData data = getSlotData(villager, slot);

        return data == null || data.item().isEmpty()
                ? -1L
                : data.lastUpdated();
    }

    public static boolean hasWaited(
            Villager villager,
            int slot,
            long gameTime,
            long requiredTicks
    ) {
        long lastUpdated = getLastUpdatedTick(villager, slot);

        return lastUpdated >= 0L
                && gameTime >= lastUpdated
                && gameTime - lastUpdated >= requiredTicks;
    }

    private static SlotData getSlotData(
            Villager villager,
            int slot
    ) {
        List<SlotData> data = villager.getAttached(INVENTORY_DATA);

        if (data == null || slot < 0 || slot >= data.size()) {
            return null;
        }

        return data.get(slot);
    }

    private static SlotData newSlot(
            ItemStack stack,
            long gameTime
    ) {
        return new SlotData(
                stack.copyWithCount(1),
                stack.getCount(),
                gameTime,
                gameTime
        );
    }

    private static SlotData emptySlot() {
        return new SlotData(
                ItemStack.EMPTY,
                0,
                0L,
                0L
        );
    }

    private record SlotData(
            ItemStack item,
            int count,
            long firstPickedUp,
            long lastUpdated
    ) {
    }
}