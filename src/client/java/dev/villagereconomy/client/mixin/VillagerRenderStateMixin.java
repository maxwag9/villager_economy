package dev.villagereconomy.client.mixin;

import dev.villagereconomy.client.render.VillagerEatingRenderStateAccess;
import net.minecraft.client.renderer.entity.state.VillagerRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

@Mixin(VillagerRenderState.class)
public abstract class VillagerRenderStateMixin
        implements VillagerEatingRenderStateAccess {

    @Unique
    private boolean villagerEconomy$eating;

    @Unique
    private float villagerEconomy$eatProgress;

    @Unique
    private boolean villagerEconomy$noseRemoved;

    @Override
    public void villagerEconomy$setEating(
            boolean eating,
            float progress
    ) {
        villagerEconomy$eating = eating;
        villagerEconomy$eatProgress = progress;
    }

    @Override
    public boolean villagerEconomy$isEating() {
        return villagerEconomy$eating;
    }

    @Override
    public float villagerEconomy$getEatingProgress() {
        return villagerEconomy$eatProgress;
    }

    @Override
    public void villagerEconomy$setNoseRemoved(boolean removed) {
        villagerEconomy$noseRemoved = removed;
    }

    @Override
    public boolean villagerEconomy$hasNoNose() {
        return villagerEconomy$noseRemoved;
    }
}