package dev.villagereconomy.client.mixin;

import dev.villagereconomy.client.render.VillagerEatingRenderStateAccess;
import net.minecraft.client.model.npc.VillagerModel;
import net.minecraft.client.renderer.entity.state.VillagerRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(VillagerModel.class)
public abstract class VillagerModelMixin {
    @Inject(
            method = "setupAnim(Lnet/minecraft/client/renderer/entity/state/VillagerRenderState;)V",
            at = @At("TAIL")
    )
    private void villagerEconomy$updateNose(
            VillagerRenderState state,
            CallbackInfo ci
    ) {
        boolean removed =
                ((VillagerEatingRenderStateAccess) (Object) state)
                        .villagerEconomy$hasNoNose();

        ((VillagerModel) (Object) this)
                .getHead()
                .getChild("nose")
                .visible = !removed;
    }
}