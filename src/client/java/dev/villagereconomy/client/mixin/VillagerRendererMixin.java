package dev.villagereconomy.client.mixin;

import dev.villagereconomy.client.render.VillagerEatingRenderStateAccess;
import dev.villagereconomy.trading.VillagerHunger;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.entity.VillagerRenderer;
import net.minecraft.client.renderer.entity.state.HoldingEntityRenderState;
import net.minecraft.client.renderer.entity.state.VillagerRenderState;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.item.Items;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(VillagerRenderer.class)
public abstract class VillagerRendererMixin {
    @Inject(
            method = "extractRenderState",
            at = @At("TAIL")
    )
    private void villagerEconomy$extractHeldItem(
            Villager villager,
            VillagerRenderState state,
            float partialTicks,
            CallbackInfo ci
    ) {
        HoldingEntityRenderState.extractHoldingEntityRenderState(
                villager,
                state,
                Minecraft.getInstance().getItemModelResolver()
        );

        VillagerEatingRenderStateAccess access =
                (VillagerEatingRenderStateAccess) (Object) state;

        var heldItem = villager.getMainHandItem();

        boolean breedingItem = heldItem.is(ItemTags.COW_FOOD)
                || heldItem.is(ItemTags.SHEEP_FOOD)
                || heldItem.is(ItemTags.PIG_FOOD)
                || heldItem.is(ItemTags.CHICKEN_FOOD);

        boolean drinking = VillagerHunger.isDrinking(villager);

        boolean eating = VillagerHunger.isFood(heldItem)
                || breedingItem
                || drinking;

        float progress = drinking
                && heldItem.is(Items.GLASS_BOTTLE)
                ? 0.0F
                : ((villager.tickCount + partialTicks) % 30.0F) / 30.0F;

        access.villagerEconomy$setEating(eating, progress);
        access.villagerEconomy$setNoseRemoved(
                VillagerHunger.hasNoNose(villager)
        );
    }
}