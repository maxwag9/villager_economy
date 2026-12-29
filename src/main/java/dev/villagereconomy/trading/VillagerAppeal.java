
package dev.villagereconomy.trading;

import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

public final class VillagerAppeal {
    private static final float GENERAL_APPEAL = 0.10F;
    private static final float FOOD_SURPLUS_APPEAL = 0.005F;

    private static final TagKey<Item> TRADE_EXCLUDED = TagKey.create(
            Registries.ITEM,
            Identifier.fromNamespaceAndPath(
                    "villager_economy",
                    "trade_excluded"
            )
    );

    private VillagerAppeal() {
    }

    public static float getBuyAppeal(
            Villager buyer,
            ItemStack offered
    ) {
        if (!isTradeable(offered)) {
            return 0.0F;
        }

        int foodPoints = VillagerHunger.getFoodPoints(offered);
        float hunger = VillagerHunger.getHunger(buyer);

        if (foodPoints > 0) {
            int missing = VillagerHunger.FOOD_RESERVE_POINTS
                    - VillagerHunger.getFoodStockPoints(buyer);

            if (missing <= 0) {
                return FOOD_SURPLUS_APPEAL;
            }

            int usefulPoints = Math.min(missing, foodPoints);

            float appeal = 0.10F
                    + 0.90F * usefulPoints / (float) missing;

            if (hunger <= VillagerHunger.URGENT_THRESHOLD) {
                appeal = Math.max(0.95F, appeal);
            } else if (hunger < VillagerHunger.NORMAL_THRESHOLD) {
                appeal += 0.15F;
            }

            return Math.min(1.0F, appeal);
        }

        if (hunger <= VillagerHunger.URGENT_THRESHOLD) {
            return 0.0F;
        }

        return GENERAL_APPEAL;
    }

    public static boolean isTradeable(ItemStack stack) {
        return !stack.isEmpty()
                && !stack.is(TRADE_EXCLUDED)
                && !stack.has(DataComponents.WEAPON)
                && !stack.has(DataComponents.ATTACK_RANGE)
                && !stack.has(DataComponents.PIERCING_WEAPON)
                && !stack.has(DataComponents.KINETIC_WEAPON)
                && !stack.has(DataComponents.BLOCKS_ATTACKS);
    }
}
