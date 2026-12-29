package dev.villagereconomy.integration.jade;

import dev.villagereconomy.trading.VillagerHunger;
import dev.villagereconomy.trading.VillagerLivestockManagement;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.entity.animal.chicken.Chicken;
import net.minecraft.world.entity.animal.cow.Cow;
import net.minecraft.world.entity.animal.pig.Pig;
import net.minecraft.world.entity.animal.sheep.Sheep;
import net.minecraft.world.entity.npc.villager.Villager;
import org.jspecify.annotations.Nullable;
import snownee.jade.api.EntityAccessor;
import snownee.jade.api.IWailaClientRegistration;
import snownee.jade.api.IWailaCommonRegistration;
import snownee.jade.api.IWailaPlugin;
import snownee.jade.api.StreamServerDataProvider;
import snownee.jade.api.WailaPlugin;

public final class VillagerEconomyJadePlugin implements IWailaPlugin {
    public static final Identifier DATA_ID =
            Identifier.fromNamespaceAndPath(
                    "villager_economy",
                    "livestock_data"
            );

    @Override
    public void register(IWailaCommonRegistration registration) {
        registration.registerEntityDataProvider(
                LivestockDataProvider.INSTANCE,
                Animal.class
        );

        registration.registerEntityDataProvider(
                LivestockDataProvider.INSTANCE,
                Villager.class
        );
    }

    @Override
    public void registerClient(IWailaClientRegistration registration) {
        try {
            Class<?> helper = Class.forName(
                    "dev.villagereconomy.client.integration.jade.VillagerEconomyJadeClient"
            );

            helper.getMethod(
                    "register",
                    IWailaClientRegistration.class
            ).invoke(null, registration);

        } catch (ClassNotFoundException ignored) {
        } catch (ReflectiveOperationException exception) {
            throw new RuntimeException(
                    "Failed to register Villager Economy Jade client providers",
                    exception
            );
        }
    }

    public record LivestockCounts(
            int sheep,
            int pigs,
            int chickens,
            int cows
    ) {
    }

    public record LivestockData(
            int type,
            int herdColor,
            LivestockCounts livestock,
            int hungerPercent
    ) {
    }

    public static final class LivestockDataProvider
            implements StreamServerDataProvider<EntityAccessor, LivestockData> {

        public static final LivestockDataProvider INSTANCE =
                new LivestockDataProvider();

        private static final StreamCodec<
                RegistryFriendlyByteBuf,
                LivestockCounts
                > COUNTS_CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT,
                LivestockCounts::sheep,
                ByteBufCodecs.VAR_INT,
                LivestockCounts::pigs,
                ByteBufCodecs.VAR_INT,
                LivestockCounts::chickens,
                ByteBufCodecs.VAR_INT,
                LivestockCounts::cows,
                LivestockCounts::new
        );

        private static final StreamCodec<
                RegistryFriendlyByteBuf,
                LivestockData
                > CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT,
                LivestockData::type,
                ByteBufCodecs.VAR_INT,
                LivestockData::herdColor,
                COUNTS_CODEC,
                LivestockData::livestock,
                ByteBufCodecs.VAR_INT,
                LivestockData::hungerPercent,
                LivestockData::new
        );

        @Override
        public @Nullable LivestockData streamData(EntityAccessor accessor) {
            if (accessor.getEntity() instanceof Animal animal) {
                if (!(animal instanceof Sheep
                        || animal instanceof Pig
                        || animal instanceof Chicken
                        || animal instanceof Cow)) {
                    return null;
                }

                return new LivestockData(
                        1,
                        VillagerLivestockManagement.getHerdColor(animal),
                        new LivestockCounts(0, 0, 0, 0),
                        -1
                );
            }

            if (accessor.getEntity() instanceof Villager villager) {
                int herdColor = -1;

                LivestockCounts counts = new LivestockCounts(
                        0, 0, 0, 0
                );

                if (VillagerLivestockManagement.hasHerdProfile(villager)) {
                    herdColor =
                            VillagerLivestockManagement.getHerdColor(villager);

                    var herd = VillagerLivestockManagement.getHerdCounts(
                            villager
                    );

                    counts = new LivestockCounts(
                            herd.sheep(),
                            herd.pigs(),
                            herd.chickens(),
                            herd.cows()
                    );
                }

                int hunger = Math.round(
                        VillagerHunger.getHunger(villager)
                );

                return new LivestockData(
                        2,
                        herdColor,
                        counts,
                        hunger
                );
            }

            return null;
        }

        @Override
        public StreamCodec<RegistryFriendlyByteBuf, LivestockData> streamCodec() {
            return CODEC;
        }

        @Override
        public Identifier getUid() {
            return DATA_ID;
        }
    }
}