package dev.villagereconomy.client.render;

import net.fabricmc.fabric.api.client.rendering.v1.LivingEntityRenderLayerRegistrationCallback;
import net.minecraft.client.renderer.entity.VillagerRenderer;

public final class VillagerShearsRenderer {
    private VillagerShearsRenderer() {
    }

    public static void initialize() {
        LivingEntityRenderLayerRegistrationCallback.EVENT.register(
                (entityType, entityRenderer, registrationHelper, context) -> {
                    if (entityRenderer instanceof VillagerRenderer villagerRenderer) {
                        registrationHelper.register(
                                new VillagerEatingItemLayer(villagerRenderer)
                        );
                    }
                }
        );
    }
}