package dev.villagereconomy.client.integration.jade;

import dev.villagereconomy.integration.jade.VillagerEconomyJadePlugin;
import dev.villagereconomy.trading.VillagerLivestockManagement;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FontDescription;
import net.minecraft.network.chat.TextColor;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.entity.npc.villager.VillagerProfession;
import snownee.jade.api.EntityAccessor;
import snownee.jade.api.IEntityComponentProvider;
import snownee.jade.api.IWailaClientRegistration;
import snownee.jade.api.ITooltip;
import snownee.jade.api.config.IPluginConfig;

import java.util.Optional;

public final class VillagerEconomyJadeClient {
    private static final Identifier ANIMAL_ID =
            Identifier.fromNamespaceAndPath(
                    "villager_economy",
                    "livestock_owner"
            );

    private static final Identifier VILLAGER_ID =
            Identifier.fromNamespaceAndPath(
                    "villager_economy",
                    "livestock_herd"
            );

    private static final Identifier HUNGER_FONT =
            Identifier.fromNamespaceAndPath(
                    "villager_economy",
                    "hunger"
            );

    private static final char FOOD_FULL = '\uE000';
    private static final char FOOD_HALF = '\uE001';
    private static final char FOOD_EMPTY = '\uE002';

    private VillagerEconomyJadeClient() {
    }

    public static void register(IWailaClientRegistration registration) {
        registration.registerEntityComponent(
                AnimalComponentProvider.INSTANCE,
                Animal.class
        );

        registration.registerEntityComponent(
                VillagerComponentProvider.INSTANCE,
                Villager.class
        );
    }

    private static Optional<VillagerEconomyJadePlugin.LivestockData> getData(
            EntityAccessor accessor
    ) {
        return VillagerEconomyJadePlugin.LivestockDataProvider.INSTANCE
                .decodeFromData(accessor);
    }

    private static Component herdSwatch(int color) {
        return Component.literal("⬛").withStyle(
                style -> style.withColor(TextColor.fromRgb(color))
        );
    }

    private static String createFoodBar(int hungerPercent) {
        int clampedHunger = Math.max(0, Math.min(100, hungerPercent));

        int halfUnits = Math.round(
                clampedHunger * 8.0F / 100.0F
        );

        StringBuilder result = new StringBuilder(4);

        for (int i = 0; i < 4; i++) {
            int fill = halfUnits - (3 - i) * 2;

            result.append(
                    fill >= 2
                            ? FOOD_FULL
                            : fill == 1
                            ? FOOD_HALF
                            : FOOD_EMPTY
            );
        }

        return result.toString();
    }

    private static final class AnimalComponentProvider
            implements IEntityComponentProvider {

        private static final AnimalComponentProvider INSTANCE =
                new AnimalComponentProvider();

        @Override
        public void appendTooltip(
                ITooltip tooltip,
                EntityAccessor accessor,
                IPluginConfig config
        ) {
            Optional<VillagerEconomyJadePlugin.LivestockData> optional =
                    getData(accessor);

            if (optional.isEmpty() || optional.get().type() != 1) {
                return;
            }

            int color = optional.get().herdColor();

            if (color < 0) {
                tooltip.add(Component.translatable(
                        "villager_economy.jade.livestock.unassigned"
                ));
            } else {
                tooltip.add(
                        Component.translatable(
                                "villager_economy.jade.livestock.herd_color"
                        ).append(herdSwatch(color))
                );
            }
        }

        @Override
        public Identifier getUid() {
            return ANIMAL_ID;
        }
    }

    private static final class VillagerComponentProvider
            implements IEntityComponentProvider {

        private static final VillagerComponentProvider INSTANCE =
                new VillagerComponentProvider();

        @Override
        public void appendTooltip(
                ITooltip tooltip,
                EntityAccessor accessor,
                IPluginConfig config
        ) {
            Optional<VillagerEconomyJadePlugin.LivestockData> optional =
                    getData(accessor);

            if (optional.isEmpty()
                    || optional.get().type() != 2
                    || !(accessor.getEntity() instanceof Villager villager)) {
                return;
            }

            var data = optional.get();
            var counts = data.livestock();

            if (VillagerLivestockManagement.hasHerdProfile(villager)) {
                tooltip.add(
                        Component.translatable(
                                "villager_economy.jade.livestock.herd_color"
                        ).append(herdSwatch(data.herdColor()))
                );

                if (villager.getVillagerData().profession()
                        .is(VillagerProfession.SHEPHERD)) {
                    tooltip.add(Component.translatable(
                            "villager_economy.jade.livestock.sheep",
                            counts.sheep(),
                            30
                    ));
                } else if (villager.getVillagerData().profession()
                        .is(VillagerProfession.BUTCHER)) {
                    tooltip.add(Component.translatable(
                            "villager_economy.jade.livestock.pigs",
                            counts.pigs(),
                            20
                    ));

                    tooltip.add(Component.translatable(
                            "villager_economy.jade.livestock.chickens",
                            counts.chickens(),
                            30
                    ));
                } else if (villager.getVillagerData().profession()
                        .is(VillagerProfession.LEATHERWORKER)) {
                    tooltip.add(Component.translatable(
                            "villager_economy.jade.livestock.cows",
                            counts.cows(),
                            20
                    ));
                }
            }

            Component hungerBar = Component.literal(
                    createFoodBar(data.hungerPercent())
            ).withStyle(
                    style -> style.withFont(
                            new FontDescription.Resource(HUNGER_FONT)
                    ).withColor(0xFFFFFF)
            );

            tooltip.add(
                    Component.translatable(
                            "villager_economy.jade.hunger"
                    ).append(hungerBar)
            );
        }

        @Override
        public Identifier getUid() {
            return VILLAGER_ID;
        }
    }
}