
package dev.villagereconomy.trading;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.trading.MerchantOffer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

public final class VillagerTrading {
    private static final Logger LOGGER =
            LoggerFactory.getLogger("villager_economy");

    private static final long CHECK_INTERVAL = 20L;
    private static final double TRADE_RANGE_SQUARED = 9.0;

    private static final int PRICE_NUMERATOR = 4;
    private static final int PRICE_DENOMINATOR = 5;

    private VillagerTrading() {
    }

    public static void initialize() {
        ServerTickEvents.END_LEVEL_TICK.register(
                VillagerTrading::tickLevel
        );
    }

    private static void tickLevel(ServerLevel level) {
        if (level.getGameTime() % CHECK_INTERVAL != 0L) {
            return;
        }

        List<Villager> villagers = new ArrayList<>();

        for (Entity entity : level.getAllEntities()) {
            if (entity instanceof Villager villager
                    && villager.isAlive()
                    && !villager.isBaby()) {
                villagers.add(villager);
            }
        }

        for (Villager seller : villagers) {
            if (!canParticipate(seller, level)) {
                continue;
            }

            List<Villager> buyers = new ArrayList<>(villagers);

            buyers.remove(seller);

            buyers.sort(
                    Comparator.comparingDouble(
                            (Villager candidate) -> seller.distanceToSqr(candidate)
                    ).thenComparing(Villager::getUUID)
            );

            for (Villager buyer : buyers) {
                if (!canParticipate(buyer, level)
                        || seller.distanceToSqr(buyer)
                        > TRADE_RANGE_SQUARED) {
                    continue;
                }

                if (tryTrade(seller, buyer)) {
                    VillagerHunger.markTraded(seller, level);
                    VillagerHunger.markTraded(buyer, level);
                    break;
                }
            }
        }
    }

    private static boolean canParticipate(
            Villager villager,
            ServerLevel level
    ) {
        return villager.isAlive()
                && !villager.isBaby()
                && !VillagerHunger.isEating(villager)
                && VillagerHunger.canTrade(villager, level);
    }

    private static boolean tryTrade(
            Villager seller,
            Villager buyer
    ) {
        SimpleContainer sellerInventory = seller.getInventory();
        SimpleContainer buyerInventory = buyer.getInventory();

        List<Candidate> candidates = new ArrayList<>();

        for (MerchantOffer offer : buyer.getOffers()) {
            if (offer.isOutOfStock()) {
                continue;
            }

            ItemStack wanted = offer.getResult().copy();
            ItemStack costA = offer.getBaseCostA().copy();
            ItemStack costB = offer.getCostB().copy();

            if (wanted.isEmpty()
                    || costA.isEmpty()
                    || !VillagerAppeal.isTradeable(wanted)
                    || !VillagerAppeal.isTradeable(costA)
                    || (!costB.isEmpty()
                    && !VillagerAppeal.isTradeable(costB))) {
                continue;
            }

            if (!canSellFood(seller, wanted)) {
                continue;
            }

            List<ItemStack> payments = discountPayments(costA, costB);

            PreparedTrade prepared = prepareTrade(
                    sellerInventory,
                    buyerInventory,
                    wanted,
                    payments
            );

            if (prepared == null) {
                continue;
            }

            float appeal = VillagerAppeal.getBuyAppeal(
                    buyer,
                    wanted
            );

            if (!Float.isFinite(appeal)) {
                continue;
            }

            appeal = Math.max(0.0F, Math.min(1.0F, appeal));

            if (appeal <= 0.0F) {
                continue;
            }

            candidates.add(
                    new Candidate(
                            offer,
                            wanted,
                            appeal,
                            prepared
                    )
            );
        }

        candidates.sort(
                Comparator.comparingDouble(Candidate::appeal)
                        .reversed()
        );

        for (Candidate candidate : candidates) {
            if (buyer.getRandom().nextFloat() >= candidate.appeal()) {
                continue;
            }

            commitInventory(
                    sellerInventory,
                    candidate.prepared().sellerAfter()
            );

            commitInventory(
                    buyerInventory,
                    candidate.prepared().buyerAfter()
            );

            candidate.offer().increaseUses();

            ItemStack soldItems = candidate.prepared().soldItems();

            LOGGER.info(
                    "Villager {} bought {}x {} from villager {} using {} payment stack(s).",
                    buyer.getUUID(),
                    soldItems.getCount(),
                    soldItems.getHoverName().getString(),
                    seller.getUUID(),
                    candidate.prepared().paidItems().size()
            );

            return true;
        }

        return false;
    }

    private static boolean canSellFood(
            Villager seller,
            ItemStack wanted
    ) {
        if (!VillagerHunger.isFood(wanted)) {
            return true;
        }

        if (VillagerHunger.getHunger(seller)
                < VillagerHunger.NORMAL_THRESHOLD) {
            return false;
        }

        int remainingFoodPoints =
                VillagerHunger.getFoodStockPoints(seller)
                        - VillagerHunger.getFoodPoints(wanted);

        return remainingFoodPoints
                >= VillagerHunger.FOOD_RESERVE_POINTS;
    }

    private static List<ItemStack> discountPayments(
            ItemStack costA,
            ItemStack costB
    ) {
        List<ItemStack> combined = new ArrayList<>();

        addMergedPayment(combined, costA);
        addMergedPayment(combined, costB);

        List<ItemStack> discounted = new ArrayList<>();

        for (ItemStack payment : combined) {
            int count = (int) (
                    (long) payment.getCount() * PRICE_NUMERATOR
                            / PRICE_DENOMINATOR
            );

            if (count > 0) {
                discounted.add(payment.copyWithCount(count));
            }
        }

        return discounted;
    }

    private static void addMergedPayment(
            List<ItemStack> payments,
            ItemStack incoming
    ) {
        if (incoming.isEmpty()) {
            return;
        }

        for (ItemStack existing : payments) {
            if (ItemStack.isSameItemSameComponents(existing, incoming)) {
                existing.grow(incoming.getCount());
                return;
            }
        }

        payments.add(incoming.copy());
    }

    private static ItemStack discountPayment(ItemStack original) {
        if (original.isEmpty()) {
            return ItemStack.EMPTY;
        }

        int discountedCount = Math.max(
                1,
                (int) (
                        (long) original.getCount()
                                * PRICE_NUMERATOR
                                / PRICE_DENOMINATOR
                )
        );

        return original.copyWithCount(discountedCount);
    }

    private static PreparedTrade prepareTrade(
            SimpleContainer sellerInventory,
            SimpleContainer buyerInventory,
            ItemStack wanted,
            List<ItemStack> payments
    ) {
        SimpleContainer sellerAfter = copyInventory(sellerInventory);
        SimpleContainer buyerAfter = copyInventory(buyerInventory);

        ItemStack soldItems = removeMatching(
                sellerAfter,
                wanted,
                wanted.getCount()
        );

        if (soldItems.getCount() != wanted.getCount()) {
            return null;
        }

        List<ItemStack> paidItems = new ArrayList<>();

        for (ItemStack payment : payments) {
            if (payment.isEmpty()) {
                continue;
            }

            ItemStack removed = removeMatching(
                    buyerAfter,
                    payment,
                    payment.getCount()
            );

            if (removed.getCount() != payment.getCount()) {
                return null;
            }

            paidItems.add(removed);
        }

        for (ItemStack payment : paidItems) {
            if (!addCompletely(sellerAfter, payment)) {
                return null;
            }
        }

        if (!addCompletely(buyerAfter, soldItems)) {
            return null;
        }

        return new PreparedTrade(
                sellerAfter,
                buyerAfter,
                soldItems.copy(),
                List.copyOf(paidItems)
        );
    }

    private static boolean addCompletely(
            SimpleContainer inventory,
            ItemStack stack
    ) {
        return inventory.addItem(stack.copy()).isEmpty();
    }

    private static SimpleContainer copyInventory(
            SimpleContainer source
    ) {
        SimpleContainer copy = new SimpleContainer(
                source.getContainerSize()
        );

        for (int slot = 0; slot < source.getContainerSize(); slot++) {
            copy.setItem(
                    slot,
                    source.getItem(slot).copy()
            );
        }

        return copy;
    }

    private static void commitInventory(
            SimpleContainer destination,
            SimpleContainer source
    ) {
        for (int slot = 0; slot < destination.getContainerSize(); slot++) {
            destination.setItem(
                    slot,
                    source.getItem(slot).copy()
            );
        }
    }

    private static ItemStack removeMatching(
            SimpleContainer inventory,
            ItemStack template,
            int amount
    ) {
        if (template.isEmpty() || amount <= 0) {
            return ItemStack.EMPTY;
        }

        int remaining = amount;
        ItemStack removed = ItemStack.EMPTY;

        for (int slot = 0;
             slot < inventory.getContainerSize() && remaining > 0;
             slot++) {
            ItemStack stack = inventory.getItem(slot);

            if (!ItemStack.isSameItemSameComponents(stack, template)) {
                continue;
            }

            int amountToRemove = Math.min(
                    remaining,
                    stack.getCount()
            );

            ItemStack part = stack.split(amountToRemove);

            if (removed.isEmpty()) {
                removed = part;
            } else {
                removed.grow(part.getCount());
            }

            if (stack.isEmpty()) {
                inventory.setItem(slot, ItemStack.EMPTY);
            }

            remaining -= amountToRemove;
        }

        return removed;
    }

    private record Candidate(
            MerchantOffer offer,
            ItemStack wanted,
            float appeal,
            PreparedTrade prepared
    ) {
    }

    private record PreparedTrade(
            SimpleContainer sellerAfter,
            SimpleContainer buyerAfter,
            ItemStack soldItems,
            List<ItemStack> paidItems
    ) {
    }
}
