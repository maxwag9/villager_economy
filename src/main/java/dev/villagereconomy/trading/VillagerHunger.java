package dev.villagereconomy.trading;

import net.fabricmc.fabric.api.attachment.v1.AttachmentSyncPredicate;
import net.minecraft.core.particles.ItemParticleOption;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.SimpleContainer;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry;
import net.fabricmc.fabric.api.attachment.v1.AttachmentType;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.component.DataComponents;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.entity.schedule.Activity;
import net.minecraft.world.food.FoodProperties;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemUseAnimation;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.Consumable;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

public final class VillagerHunger {
    public static final float NORMAL_THRESHOLD = 100.0F;
    public static final float URGENT_THRESHOLD = 20.0F;
    public static final int FOOD_RESERVE_POINTS = 40;

    private static final long HUNGER_DECAY_INTERVAL = 1200L;
    private static final long STARVATION_DAMAGE_INTERVAL = 200L;
    private static final long FOOD_SHARING_INTERVAL = 100L;

    private static final double FOOD_SHARING_RADIUS = 8.0;

    public static final long TRADE_COOLDOWN = 1200L;

    private static final long EATING_DURATION_TICKS = 30L;
    private static final long EATING_SOUND_INTERVAL = 5L;
    private static final long EMPTY_BOTTLE_HOLD_TICKS = 20L;
    private static final long ITEM_USE_DELAY_TICKS = 100L;
    private static final AttachmentType<Boolean> DRINKING =
            AttachmentRegistry.create(
                    Identifier.fromNamespaceAndPath(
                            "villager_economy",
                            "drinking"
                    ),
                    builder -> builder
                            .initializer(() -> false)
                            .persistent(Codec.BOOL)
                            .syncWith(
                                    ByteBufCodecs.BOOL,
                                    AttachmentSyncPredicate.all()
                            )
            );

    private static final AttachmentType<Long> DRINK_FINISH_TICK =
            AttachmentRegistry.createPersistent(
                    Identifier.fromNamespaceAndPath(
                            "villager_economy",
                            "drink_finish_tick"
                    ),
                    Codec.LONG
            );

    private static final AttachmentType<Long> EMPTY_BOTTLE_DROP_TICK =
            AttachmentRegistry.createPersistent(
                    Identifier.fromNamespaceAndPath(
                            "villager_economy",
                            "empty_bottle_drop_tick"
                    ),
                    Codec.LONG
            );
    private static final Codec<HungerData> DATA_CODEC =
            RecordCodecBuilder.create(instance -> instance.group(
                    Codec.FLOAT.fieldOf("hunger")
                            .forGetter(HungerData::hunger),
                    Codec.LONG.fieldOf("last_hunger_tick")
                            .forGetter(HungerData::lastHungerTick),
                    Codec.LONG.fieldOf("next_trade_tick")
                            .forGetter(HungerData::nextTradeTick),
                    Codec.LONG.fieldOf("next_starvation_damage_tick")
                            .forGetter(HungerData::nextStarvationDamageTick),
                    Codec.LONG.optionalFieldOf("next_food_share_tick", 0L)
                            .forGetter(HungerData::nextFoodShareTick),
                    Codec.FLOAT.optionalFieldOf("pending_food_points", 0.0F)
                            .forGetter(HungerData::pendingFoodPoints),
                    Codec.LONG.optionalFieldOf("eating_start_tick", 0L)
                            .forGetter(HungerData::eatingStartTick),
                    Codec.LONG.optionalFieldOf("eating_finish_tick", 0L)
                            .forGetter(HungerData::eatingFinishTick),
                    ItemStack.CODEC.optionalFieldOf("eating_food", ItemStack.EMPTY)
                            .forGetter(HungerData::eatingFood)
            ).apply(instance, HungerData::new));
    private static final AttachmentType<HungerData> DATA =
            AttachmentRegistry.createPersistent(
                    Identifier.fromNamespaceAndPath(
                            "villager_economy",
                            "hunger"
                    ),
                    DATA_CODEC
            );
    private static final int NOSELESS_EMERALD_THRESHOLD = 6 * 64; // Villager inventory has 7 stacks and this is 6 so that's great, rich villager.

    private static final AttachmentType<Boolean> NOSE_REMOVED =
            AttachmentRegistry.create(
                    Identifier.fromNamespaceAndPath(
                            "villager_economy",
                            "nose_removed"
                    ),
                    builder -> builder
                            .initializer(() -> false)
                            .persistent(Codec.BOOL)
                            .syncWith(
                                    ByteBufCodecs.BOOL,
                                    AttachmentSyncPredicate.all()
                            )
            );
    private VillagerHunger() {
    }

    public static void initialize() {
        ServerTickEvents.END_LEVEL_TICK.register(
                VillagerHunger::tickLevel
        );
    }
    private static void updateNoseStatus(Villager villager) {
        int emeraldCount = 0;

        for (ItemStack stack : villager.getInventory().getItems()) {
            if (stack.is(Items.EMERALD)) {
                emeraldCount += stack.getCount();
            }
        }

        boolean shouldRemoveNose =
                emeraldCount >= NOSELESS_EMERALD_THRESHOLD;

        Boolean current = villager.getAttached(NOSE_REMOVED);

        if (current == null || current != shouldRemoveNose) {
            villager.setAttached(NOSE_REMOVED, shouldRemoveNose);
        }
    }

    public static boolean hasNoNose(Villager villager) {
        return Boolean.TRUE.equals(villager.getAttached(NOSE_REMOVED));
    }
    private static void tickLevel(ServerLevel level) {
        long gameTime = level.getGameTime();
        boolean hungerTick = gameTime % 20L == 0L;

        List<Villager> villagers = new ArrayList<>();

        for (Entity entity : level.getAllEntities()) {
            if (!(entity instanceof Villager villager) || !villager.isAlive()) {
                continue;
            }

            villagers.add(villager);
            VillagerInventoryTracking.update(villager, gameTime);
            HungerData data = villager.getAttached(DATA);

            float hunger = data == null
                    ? NORMAL_THRESHOLD
                    : data.hunger();

            boolean sleepTime = isSleepTime(villager);

            if (sleepTime && hunger <= URGENT_THRESHOLD) {
                wakeForUrgentHunger(villager, hunger);
            }

            if (data != null && data.pendingFoodPoints() > 0.0F) {
                if (sleepTime && hunger > URGENT_THRESHOLD) {
                    pauseEatingForSleep(villager, level, data);
                } else {
                    tickEating(villager, level, gameTime, data);
                }
            }
            tickDrinking(villager, level, gameTime);
        }

        if (!hungerTick) {
            return;
        }

        for (Villager villager : villagers) {
            tickVillager(villager, level, gameTime);
        }

        for (Villager villager : villagers) {
            if (villager.isAlive() && !isSleepTime(villager)) {
                shareFood(villager, level, gameTime);
            }
        }
    }

    private static void tickVillager(
            Villager villager,
            ServerLevel level,
            long gameTime
    ) {
        updateNoseStatus(villager);

        HungerData data = getData(villager, level);

        float hunger = data.hunger();
        long lastHungerTick = data.lastHungerTick();

        float pendingFoodPoints = data.pendingFoodPoints();
        long eatingStartTick = data.eatingStartTick();
        long eatingFinishTick = data.eatingFinishTick();
        ItemStack eatingFood = data.eatingFood();

        if (gameTime < lastHungerTick) {
            lastHungerTick = gameTime;
        } else {
            long elapsed = gameTime - lastHungerTick;
            long decayIntervals = elapsed / HUNGER_DECAY_INTERVAL;

            if (decayIntervals > 0L) {
                hunger = Math.max(
                        0.0F,
                        hunger - decayIntervals
                );

                lastHungerTick += decayIntervals
                        * HUNGER_DECAY_INTERVAL;
            }
        }

        boolean sleepTime = isSleepTime(villager);

        if (sleepTime && hunger <= URGENT_THRESHOLD) {
            wakeForUrgentHunger(villager, hunger);
        }

        if (pendingFoodPoints <= 0.0F
                && hunger < NORMAL_THRESHOLD
                && (!sleepTime || hunger <= URGENT_THRESHOLD)
                && villager.getMainHandItem().isEmpty()
                && !villager.isUsingItem()) {

            pendingFoodPoints = startEatingFood(villager, level);

            if (pendingFoodPoints > 0.0F) {
                eatingStartTick = gameTime;
                eatingFinishTick = gameTime + EATING_DURATION_TICKS;
                eatingFood = villager.getMainHandItem().copy();
            }
        }

        long nextStarvationDamageTick =
                data.nextStarvationDamageTick();

        boolean applyStarvationDamage = false;

        if (hunger > 0.0F) {
            nextStarvationDamageTick =
                    gameTime + STARVATION_DAMAGE_INTERVAL;
        } else if (gameTime >= nextStarvationDamageTick) {
            applyStarvationDamage = true;
            nextStarvationDamageTick =
                    gameTime + STARVATION_DAMAGE_INTERVAL;
        }

        villager.setAttached(
                DATA,
                new HungerData(
                        hunger,
                        lastHungerTick,
                        data.nextTradeTick(),
                        nextStarvationDamageTick,
                        data.nextFoodShareTick(),
                        pendingFoodPoints,
                        eatingStartTick,
                        eatingFinishTick,
                        eatingFood
                )
        );

        if (applyStarvationDamage && villager.isAlive()) {
            villager.hurtServer(
                    level,
                    level.damageSources().starve(),
                    1.0F
            );
        }
    }
    private static void tickEating(
            Villager villager,
            ServerLevel level,
            long gameTime,
            HungerData data
    ) {
        if (villager.isUsingItem()) {
            return;
        }
        ItemStack food = data.eatingFood().copy();

        if (food.isEmpty()) {
            ItemStack heldFood = villager.getMainHandItem();

            if (!isFood(heldFood)) {
                villager.setAttached(
                        DATA,
                        new HungerData(
                                data.hunger(),
                                data.lastHungerTick(),
                                data.nextTradeTick(),
                                data.nextStarvationDamageTick(),
                                data.nextFoodShareTick(),
                                0.0F,
                                0L,
                                0L,
                                ItemStack.EMPTY
                        )
                );

                return;
            }

            food = heldFood.copy();

            data = new HungerData(
                    data.hunger(),
                    data.lastHungerTick(),
                    data.nextTradeTick(),
                    data.nextStarvationDamageTick(),
                    data.nextFoodShareTick(),
                    data.pendingFoodPoints(),
                    data.eatingStartTick(),
                    data.eatingFinishTick(),
                    food
            );

            villager.setAttached(DATA, data);
        }

        ItemStack held = villager.getMainHandItem();

        boolean sameFood = !held.isEmpty()
                && ItemStack.isSameItemSameComponents(held, food);

        if (sameFood) {
            ItemStack excess = held.copy();
            excess.shrink(food.getCount());

            if (!excess.isEmpty()) {
                returnStack(villager, level, excess);
            }
        } else if (!held.isEmpty()) {
            returnHeldItem(villager, level);
        }

        if (!sameFood || held.getCount() != food.getCount()) {
            villager.setItemSlot(
                    EquipmentSlot.MAINHAND,
                    food.copy()
            );
        }

        long elapsed = gameTime - data.eatingStartTick();

        if (elapsed < 0L) {
            return;
        }

        if (gameTime >= data.eatingFinishTick()) {
            ItemStack remainder = food.finishUsingItem(level, villager);

            villager.setItemSlot(
                    EquipmentSlot.MAINHAND,
                    ItemStack.EMPTY
            );

            if (!remainder.isEmpty()) {
                returnStack(villager, level, remainder);
            }

            float hunger = Math.min(
                    NORMAL_THRESHOLD,
                    data.hunger() + data.pendingFoodPoints()
            );

            villager.setAttached(
                    DATA,
                    new HungerData(
                            hunger,
                            data.lastHungerTick(),
                            data.nextTradeTick(),
                            data.nextStarvationDamageTick(),
                            data.nextFoodShareTick(),
                            0.0F,
                            0L,
                            0L,
                            ItemStack.EMPTY
                    )
            );

            return;
        }

        if (elapsed % EATING_SOUND_INTERVAL != 0L) {
            return;
        }

        level.playSound(
                null,
                villager,
                SoundEvents.GENERIC_EAT.value(),
                SoundSource.NEUTRAL,
                0.5F,
                0.9F + villager.getRandom().nextFloat() * 0.2F
        );

        level.sendParticles(
                new ItemParticleOption(ParticleTypes.ITEM, food.getItem()),
                villager.getX(),
                villager.getEyeY() - 0.2,
                villager.getZ(),
                3,
                0.08,
                0.08,
                0.08,
                0.02
        );
    }
    private static void tickDrinking(
            Villager villager,
            ServerLevel level,
            long gameTime
    ) {
        if (Boolean.TRUE.equals(villager.getAttached(DRINKING))) {
            ItemStack held = villager.getMainHandItem();

            if (held.is(Items.GLASS_BOTTLE)) {
                Long dropTick = villager.getAttached(EMPTY_BOTTLE_DROP_TICK);

                if (dropTick == null) {
                    villager.setAttached(
                            EMPTY_BOTTLE_DROP_TICK,
                            gameTime + EMPTY_BOTTLE_HOLD_TICKS
                    );
                    return;
                }

                if (gameTime < dropTick) {
                    return;
                }

                ItemEntity dropped = villager.spawnAtLocation(
                        level,
                        held.copy()
                );

                if (dropped != null) {
                    villager.setItemSlot(
                            EquipmentSlot.MAINHAND,
                            ItemStack.EMPTY
                    );

                    villager.removeAttached(DRINKING);
                    villager.removeAttached(EMPTY_BOTTLE_DROP_TICK);
                    villager.removeAttached(DRINK_FINISH_TICK);
                }

                return;
            }

            if (!isDrinkable(held)) {
                villager.removeAttached(DRINKING);
                villager.removeAttached(DRINK_FINISH_TICK);
                villager.removeAttached(EMPTY_BOTTLE_DROP_TICK);
                return;
            }

            Long finishTick = villager.getAttached(DRINK_FINISH_TICK);

            if (finishTick == null) {
                Consumable consumable = held.get(DataComponents.CONSUMABLE);

                if (consumable == null) {
                    returnHeldItem(villager, level);
                    villager.removeAttached(DRINKING);
                    return;
                }

                finishTick = gameTime + Math.max(1, consumable.consumeTicks());

                villager.setAttached(DRINK_FINISH_TICK, finishTick);
            }

            if (gameTime < finishTick) {
                Consumable consumable = held.get(DataComponents.CONSUMABLE);

                if (consumable != null) {
                    int remainingTicks = (int) (finishTick - gameTime);

                    if (consumable.shouldEmitParticlesAndSounds(remainingTicks)) {
                        consumable.emitParticlesAndSounds(
                                villager.getRandom(),
                                villager,
                                held,
                                1
                        );
                    }
                }

                return;
            }

            ItemStack remainder = held.finishUsingItem(level, villager);

            villager.setItemSlot(
                    EquipmentSlot.MAINHAND,
                    ItemStack.EMPTY
            );

            villager.removeAttached(DRINK_FINISH_TICK);

            if (remainder.is(Items.GLASS_BOTTLE)) {
                villager.setItemSlot(
                        EquipmentSlot.MAINHAND,
                        remainder
                );

                villager.setAttached(
                        EMPTY_BOTTLE_DROP_TICK,
                        gameTime + EMPTY_BOTTLE_HOLD_TICKS
                );

                return;
            }

            villager.removeAttached(DRINKING);

            if (!remainder.isEmpty()) {
                returnStack(villager, level, remainder);
            }

            return;
        }

        if (villager.isSleeping()
                || villager.isUsingItem()
                || isEating(villager)
                || !villager.getMainHandItem().isEmpty()) {
            return;
        }

        HungerData hungerData = villager.getAttached(DATA);

        if (hungerData != null
                && hungerData.pendingFoodPoints() > 0.0F) {
            return;
        }

        int slot = findDrinkSlot(villager, gameTime);

        if (slot < 0) {
            return;
        }

        var inventory = villager.getInventory();
        ItemStack drink = inventory.removeItem(slot, 1);

        if (drink.isEmpty()) {
            return;
        }

        Consumable consumable = drink.get(DataComponents.CONSUMABLE);

        if (consumable == null) {
            returnStack(villager, level, drink);
            return;
        }

        villager.setItemSlot(
                EquipmentSlot.MAINHAND,
                drink
        );

        villager.setAttached(
                DRINK_FINISH_TICK,
                gameTime + Math.max(1, consumable.consumeTicks())
        );

        villager.setAttached(DRINKING, true);
    }

    private static int findDrinkSlot(
            Villager villager,
            long gameTime
    ) {
        var inventory = villager.getInventory();

        for (int slot = 0;
             slot < inventory.getContainerSize();
             slot++) {

            ItemStack stack = inventory.getItem(slot);

            if (isDrinkable(stack)
                    && VillagerInventoryTracking.hasWaited(
                    villager,
                    slot,
                    gameTime,
                    ITEM_USE_DELAY_TICKS
            )) {
                return slot;
            }
        }

        return -1;
    }

    private static boolean isDrinkable(ItemStack stack) {
        return stack.is(Items.POTION) || stack.is(Items.HONEY_BOTTLE);
    }
    public static boolean isDrinking(Villager villager) {
        return Boolean.TRUE.equals(villager.getAttached(DRINKING))
                && (isDrinkable(villager.getMainHandItem())
                || villager.getMainHandItem().is(Items.GLASS_BOTTLE));
    }
    private static void pauseEatingForSleep(
            Villager villager,
            ServerLevel level,
            HungerData data
    ) {
        ItemStack food = data.eatingFood().copy();
        ItemStack held = villager.getMainHandItem();

        if (food.isEmpty() && isFood(held)) {
            food = held.copy();
        }

        if (!food.isEmpty()) {
            if (!held.isEmpty()
                    && ItemStack.isSameItemSameComponents(held, food)) {
                ItemStack excess = held.copy();
                excess.shrink(food.getCount());

                villager.setItemSlot(
                        EquipmentSlot.MAINHAND,
                        ItemStack.EMPTY
                );

                if (!excess.isEmpty()) {
                    returnStack(villager, level, excess);
                }
            }

            returnStack(villager, level, food);
        }

        villager.setAttached(
                DATA,
                new HungerData(
                        data.hunger(),
                        data.lastHungerTick(),
                        data.nextTradeTick(),
                        data.nextStarvationDamageTick(),
                        data.nextFoodShareTick(),
                        0.0F,
                        0L,
                        0L,
                        ItemStack.EMPTY
                )
        );
    }
    public static boolean isEating(Villager villager) {
        if (!(villager.level() instanceof ServerLevel)) {
            return false;
        }

        HungerData data = villager.getAttached(DATA);

        return data != null
                && data.pendingFoodPoints() > 0.0F
                && isFood(data.eatingFood());
    }
    private static float startEatingFood(
            Villager villager,
            ServerLevel level
    ) {
        var inventory = villager.getInventory();

        int bestSlot = -1;
        int bestNutrition = 0;
        long gameTime = level.getGameTime();

        for (int slot = 0; slot < inventory.getContainerSize(); slot++) {
            ItemStack stack = inventory.getItem(slot);
            FoodProperties food = stack.get(DataComponents.FOOD);

            if (food == null
                    || food.nutrition() <= bestNutrition
                    || !VillagerInventoryTracking.hasWaited(
                    villager,
                    slot,
                    gameTime,
                    ITEM_USE_DELAY_TICKS
            )) {
                continue;
            }

            bestSlot = slot;
            bestNutrition = food.nutrition();
        }

        if (bestSlot < 0 || !makeMainHandAvailable(villager)) {
            return 0.0F;
        }

        ItemStack foodStack = inventory.removeItem(bestSlot, 1);

        if (foodStack.isEmpty()) {
            return 0.0F;
        }

        if (foodStack.get(DataComponents.CONSUMABLE) == null) {
            foodStack.set(
                    DataComponents.CONSUMABLE,
                    Consumable.builder()
                            .consumeSeconds(1.6F)
                            .animation(ItemUseAnimation.EAT)
                            .sound(SoundEvents.GENERIC_EAT)
                            .hasConsumeParticles(true)
                            .build()
            );
        }

        villager.setItemSlot(
                EquipmentSlot.MAINHAND,
                foodStack
        );

        return bestNutrition * 5.0F;
    }
    public static boolean isWorkTime(Villager villager) {
        long timeOfDay = Math.floorMod(
                villager.level().getOverworldClockTime(),
                24000L
        );

        return timeOfDay >= 2000L
                && timeOfDay < 9000L
                && villager.getBrain().isActive(Activity.WORK);
    }

    public static boolean isSleepTime(Villager villager) {
        long timeOfDay = Math.floorMod(
                villager.level().getOverworldClockTime(),
                24000L
        );

        return timeOfDay >= 12000L
                || timeOfDay < 10L
                || villager.isSleeping()
                || villager.getBrain().isActive(Activity.REST);
    }

    private static void wakeForUrgentHunger(
            Villager villager,
            float hunger
    ) {
        if (!isSleepTime(villager) || hunger > URGENT_THRESHOLD) {
            return;
        }

        if (villager.isSleeping()) {
            villager.stopSleeping();
        }

        if (villager.getBrain().isActive(Activity.REST)) {
            villager.getBrain().setActiveActivityIfPossible(Activity.IDLE);
        }
    }
    private static boolean makeMainHandAvailable(Villager villager) {
        if (villager.isUsingItem() || isDrinking(villager)) {
            return false;
        }
        ItemStack held = villager.getMainHandItem();

        if (held.isEmpty()) {
            return true;
        }

        var inventory = villager.getInventory();

        boolean alreadyStored = false;

        for (ItemStack stack : inventory.getItems()) {
            if (!stack.isEmpty()
                    && ItemStack.isSameItemSameComponents(stack, held)
                    && stack.getCount() >= held.getCount()) {
                alreadyStored = true;
                break;
            }
        }

        if (!alreadyStored) {
            ItemStack remaining = inventory.addItem(held.copy());

            if (!remaining.isEmpty()) {
                return false;
            }
        }

        villager.setItemSlot(
                EquipmentSlot.MAINHAND,
                ItemStack.EMPTY
        );

        return true;
    }

    private static void returnHeldItem(
            Villager villager,
            ServerLevel level
    ) {
        ItemStack held = villager.getMainHandItem();

        if (held.isEmpty()) {
            return;
        }

        villager.setItemSlot(
                EquipmentSlot.MAINHAND,
                ItemStack.EMPTY
        );

        returnStack(villager, level, held);
    }

    private static void returnStack(
            Villager villager,
            ServerLevel level,
            ItemStack stack
    ) {
        if (stack.isEmpty()) {
            return;
        }

        ItemStack remaining = villager.getInventory().addItem(stack);

        if (!remaining.isEmpty()) {
            villager.spawnAtLocation(level, remaining);
        }
    }

    private static void shareFood(
            Villager donor,
            ServerLevel level,
            long gameTime
    ) {
        HungerData donorData = getData(donor, level);

        if (isSleepTime(donor)
                || donorData.nextFoodShareTick() > gameTime
                || getHunger(donor) < NORMAL_THRESHOLD) {
            return;
        }

        var donorInventory = donor.getInventory();

        int bestSlot = -1;
        int bestNutrition = 0;

        for (int slot = 0; slot < donorInventory.getContainerSize(); slot++) {
            ItemStack stack = donorInventory.getItem(slot);
            FoodProperties food = stack.get(DataComponents.FOOD);

            if (food == null
                    || stack.isEmpty()
                    || food.nutrition() <= bestNutrition) {
                continue;
            }

            bestSlot = slot;
            bestNutrition = food.nutrition();
        }

        if (bestSlot < 0) {
            return;
        }

        ItemStack donorFood = donorInventory.getItem(bestSlot);

        AABB searchBox = donor.getBoundingBox().inflate(
                FOOD_SHARING_RADIUS,
                4.0,
                FOOD_SHARING_RADIUS
        );

        List<Villager> recipients = level.getEntitiesOfClass(
                Villager.class,
                searchBox,
                recipient -> recipient != donor
                        && recipient.isAlive()
                        && donor.distanceToSqr(recipient)
                        <= FOOD_SHARING_RADIUS * FOOD_SHARING_RADIUS
                        && getHunger(recipient) < NORMAL_THRESHOLD
                        && donor.hasLineOfSight(recipient)
                        && !isSleepTime(recipient)
        );

        recipients.sort(
                Comparator.comparingDouble(
                        donor::distanceToSqr
                )
        );

        for (Villager recipient : recipients) {
            ItemStack gift = donorFood.copyWithCount(1);

            ItemEntity dropped = donor.spawnAtLocation(level, gift);

            if (dropped == null) {
                continue;
            }

            donorFood.shrink(1);

            if (donorFood.isEmpty()) {
                donorInventory.setItem(bestSlot, ItemStack.EMPTY);
            }

            Vec3 direction = recipient.position()
                    .subtract(dropped.position())
                    .normalize();

            dropped.setDeltaMovement(
                    direction.x * 0.25,
                    0.20,
                    direction.z * 0.25
            );

            donor.setAttached(
                    DATA,
                    new HungerData(
                            donorData.hunger(),
                            donorData.lastHungerTick(),
                            donorData.nextTradeTick(),
                            donorData.nextStarvationDamageTick(),
                            gameTime + FOOD_SHARING_INTERVAL,
                            donorData.pendingFoodPoints(),
                            donorData.eatingStartTick(),
                            donorData.eatingFinishTick(),
                            donorData.eatingFood()
                    )
            );

            return;
        }
    }

    public static boolean shouldRejectPickup(
            Villager villager,
            ItemStack incoming
    ) {
        if (incoming.isEmpty() || isFood(incoming)) {
            return false;
        }

        SimpleContainer inventory = villager.getInventory();

        for (ItemStack stack : inventory.getItems()) {
            if (isFood(stack)) {
                return false;
            }
        }

        SimpleContainer simulated = new SimpleContainer(
                inventory.getContainerSize()
        );

        for (int slot = 0; slot < inventory.getContainerSize(); slot++) {
            simulated.setItem(slot, inventory.getItem(slot).copy());
        }

        simulated.addItem(incoming.copy());

        for (int slot = 0; slot < simulated.getContainerSize(); slot++) {
            if (simulated.getItem(slot).isEmpty()) {
                return false;
            }
        }

        return true;
    }

    public static float getHunger(Villager villager) {
        if (!(villager.level() instanceof ServerLevel level)) {
            return 100.0F;
        }

        return getData(villager, level).hunger();
    }

    public static HungerBand getBand(Villager villager) {
        float hunger = getHunger(villager);

        if (hunger >= NORMAL_THRESHOLD) {
            return HungerBand.NORMAL;
        }

        if (hunger > URGENT_THRESHOLD) {
            return HungerBand.SEARCHING_FOR_FOOD;
        }

        return HungerBand.URGENT;
    }

    public static int getFoodPoints(ItemStack stack) {
        if (stack.isEmpty()) {
            return 0;
        }

        FoodProperties food = stack.get(DataComponents.FOOD);

        if (food == null) {
            return 0;
        }

        return Math.max(0, food.nutrition())
                * 5
                * stack.getCount();
    }

    public static boolean isFood(ItemStack stack) {
        return getFoodPoints(stack) > 0;
    }

    public static int getFoodStockPoints(Villager villager) {
        int points = 0;

        for (ItemStack stack : villager.getInventory().getItems()) {
            points += getFoodPoints(stack);
        }

        return points;
    }

    public static boolean shouldPreserveFood(
            Villager villager,
            ItemStack stack
    ) {
        if (!isFood(stack)) {
            return false;
        }

        if (getHunger(villager) <= NORMAL_THRESHOLD) {
            return true;
        }

        int remainingFood = getFoodStockPoints(villager)
                - getFoodPoints(stack.copyWithCount(1));

        return remainingFood < FOOD_RESERVE_POINTS;
    }

    public static boolean canTrade(
            Villager villager,
            ServerLevel level
    ) {
        return !isSleepTime(villager)
                && level.getGameTime()
                >= getData(villager, level).nextTradeTick();
    }
    public static void markTraded(
            Villager villager,
            ServerLevel level
    ) {
        HungerData data = getData(villager, level);

        villager.setAttached(
                DATA,
                new HungerData(
                        data.hunger(),
                        data.lastHungerTick(),
                        level.getGameTime() + TRADE_COOLDOWN,
                        data.nextStarvationDamageTick(),
                        data.nextFoodShareTick(),
                        data.pendingFoodPoints(),
                        data.eatingStartTick(),
                        data.eatingFinishTick(),
                        data.eatingFood()
                )
        );
    }

    private static HungerData getData(
            Villager villager,
            ServerLevel level
    ) {
        HungerData data = villager.getAttached(DATA);

        if (data == null) {
            long gameTime = level.getGameTime();

            data = new HungerData(
                    100.0F,
                    gameTime,
                    gameTime,
                    gameTime + STARVATION_DAMAGE_INTERVAL,
                    gameTime,
                    0.0F,
                    0L,
                    0L,
                    ItemStack.EMPTY
            );

            villager.setAttached(DATA, data);
        }

        return data;
    }

    public enum HungerBand {
        NORMAL,
        SEARCHING_FOR_FOOD,
        URGENT
    }

    private record HungerData(
            float hunger,
            long lastHungerTick,
            long nextTradeTick,
            long nextStarvationDamageTick,
            long nextFoodShareTick,
            float pendingFoodPoints,
            long eatingStartTick,
            long eatingFinishTick,
            ItemStack eatingFood
    ) {
    }
}