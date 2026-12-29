package dev.villagereconomy.storage;

import com.google.common.collect.ImmutableSet;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import net.fabricmc.fabric.api.object.builder.v1.world.poi.PoiHelper;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.entity.ai.village.poi.PoiType;
import net.minecraft.world.entity.npc.villager.VillagerProfession;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;

public final class VillagerStorageProfession {
    private static final Identifier ID =
            Identifier.fromNamespaceAndPath(
                    "villager_economy",
                    "storekeeper"
            );

    public static final ResourceKey<PoiType> POI_KEY =
            ResourceKey.create(
                    Registries.POINT_OF_INTEREST_TYPE,
                    ID
            );

    public static final ResourceKey<VillagerProfession> STOREKEEPER =
            ResourceKey.create(
                    Registries.VILLAGER_PROFESSION,
                    ID
            );

    private VillagerStorageProfession() {
    }

    public static void register() {
        PoiHelper.register(
                ID,
                1,
                1,
                Blocks.TRAPPED_CHEST
        );

        Registry.register(
                BuiltInRegistries.VILLAGER_PROFESSION,
                ID,
                new VillagerProfession(
                        Component.translatable(
                                "entity.villager_economy.villager.storekeeper"
                        ),
                        holder -> holder.is(POI_KEY),
                        holder -> holder.is(POI_KEY),
                        ImmutableSet.of(Items.CHEST),
                        ImmutableSet.of(),
                        null,
                        Int2ObjectMap.ofEntries()
                )
        );
    }
}