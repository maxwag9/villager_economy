package dev.villagereconomy.client.render;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.model.npc.VillagerModel;
import net.minecraft.client.renderer.entity.RenderLayerParent;
import net.minecraft.client.renderer.entity.layers.CrossedArmsItemLayer;
import net.minecraft.client.renderer.entity.state.VillagerRenderState;

public final class VillagerEatingItemLayer
        extends CrossedArmsItemLayer<VillagerRenderState, VillagerModel> {

    public VillagerEatingItemLayer(
            RenderLayerParent<VillagerRenderState, VillagerModel> renderer
    ) {
        super(renderer);
    }

    @Override
    protected void applyTranslation(
            VillagerRenderState state,
            PoseStack poseStack
    ) {
        super.applyTranslation(state, poseStack);

        VillagerEatingRenderStateAccess eatingState =
                (VillagerEatingRenderStateAccess) (Object) state;

        if (!eatingState.villagerEconomy$isEating()) {
            return;
        }

        float progress = eatingState.villagerEconomy$getEatingProgress();

        float chew = 0.5F + 0.5F * (float) Math.sin(
                progress * Math.PI * 8.0
        );

        poseStack.translate(
                0.0F,
                0.14F + 0.06F * chew,
                -0.12F
        );
    }
}