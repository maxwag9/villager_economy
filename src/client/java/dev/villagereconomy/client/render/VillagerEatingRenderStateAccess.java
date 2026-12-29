package dev.villagereconomy.client.render;

public interface VillagerEatingRenderStateAccess {
    void villagerEconomy$setEating(
            boolean eating,
            float progress
    );

    boolean villagerEconomy$isEating();

    float villagerEconomy$getEatingProgress();

    void villagerEconomy$setNoseRemoved(boolean removed);

    boolean villagerEconomy$hasNoNose();
}