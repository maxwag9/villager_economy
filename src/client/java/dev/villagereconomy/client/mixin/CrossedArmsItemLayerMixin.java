package dev.villagereconomy.client.mixin;

import dev.villagereconomy.client.render.VillagerEatingItemLayer;
import dev.villagereconomy.client.render.VillagerEatingRenderStateAccess;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.layers.CrossedArmsItemLayer;
import net.minecraft.client.renderer.entity.state.HoldingEntityRenderState;
import net.minecraft.client.renderer.entity.state.VillagerRenderState;
import com.mojang.blaze3d.vertex.PoseStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(CrossedArmsItemLayer.class)
public abstract class CrossedArmsItemLayerMixin {

    @Inject(
            method = "submit",
            at = @At("HEAD"),
            cancellable = true
    )
    private void villagerEconomy$selectItemLayer(
            PoseStack poseStack,
            SubmitNodeCollector submitNodeCollector,
            int lightCoords,
            HoldingEntityRenderState state,
            float yRot,
            float xRot,
            CallbackInfo ci
    ) {
        if (!(state instanceof VillagerRenderState renderState)) {
            return;
        }

        boolean eatingLayer = (
                (VillagerEatingRenderStateAccess) (Object) renderState
        ).villagerEconomy$isEating();

        boolean customLayer = (
                (Object) this
        ).getClass() == VillagerEatingItemLayer.class;

        if (eatingLayer != customLayer) {
            ci.cancel();
        }
    }
}