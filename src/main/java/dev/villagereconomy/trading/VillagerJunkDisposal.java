package dev.villagereconomy.trading;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.entity.schedule.Activity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.trading.MerchantOffer;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayDeque;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.Set;

public final class VillagerJunkDisposal {
    private static final TagKey<Item> VILLAGER_DISCARDS = TagKey.create(
            Registries.ITEM,
            Identifier.fromNamespaceAndPath(
                    "villager_economy",
                    "villager_discards"
            )
    );

    private static final int GOAL_PRIORITY = 10;
    private static final int EMERGENCY_GOAL_PRIORITY = Integer.MIN_VALUE;

    private static final long MIN_SEARCH_DELAY = 100L;
    private static final int RANDOM_SEARCH_DELAY = 300;

    private static final long DISPOSAL_COOLDOWN = 100L;
    private static final long MAX_TRAVEL_TIME = 300L;

    private static final double SEARCH_RANGE = 10.0;
    private static final double ARRIVAL_RANGE_SQUARED = 2.25;
    private static final double WALK_SPEED = 0.65;

    private static final int MIN_HOLE_DEPTH = 3;
    private static final int MIN_CLIFF_DROP = 6;
    private static final int HOLE_ENCLOSURE_RADIUS = 6;
    private static final int MAX_FLUID_PIT_DEPTH = 16;

    private static final int THROW_FLIGHT_TICKS = 8;
    private static final double ITEM_GRAVITY = 0.04;
    private static final double ITEM_AIR_DRAG = 0.98;

    private static final Direction[] HORIZONTAL_DIRECTIONS = {
            Direction.NORTH,
            Direction.SOUTH,
            Direction.EAST,
            Direction.WEST
    };

    private VillagerJunkDisposal() {
    }

    public static void initialize() {
        ServerEntityEvents.ENTITY_LOAD.register((entity, level) -> {
            if (entity instanceof Villager villager) {
                villager.goalSelector.addGoal(
                        EMERGENCY_GOAL_PRIORITY,
                        new UrgentHungerGoal(villager)
                );

                villager.goalSelector.addGoal(
                        GOAL_PRIORITY,
                        new DiscardJunkGoal(villager, false)
                );
            }
        });
    }

    private static class DiscardJunkGoal extends Goal {
        protected final Villager villager;
        private final boolean emergencyMode;

        private long nextSearchTick;
        private long startedAt;

        private Item item;
        private BlockPos target;
        private BlockPos approach;
        private Path path;

        private boolean finished;
        private boolean disposed;

        private DiscardJunkGoal(
                Villager villager,
                boolean emergencyMode
        ) {
            this.villager = villager;
            this.emergencyMode = emergencyMode;

            this.setFlags(
                    emergencyMode
                            ? EnumSet.allOf(Goal.Flag.class)
                            : EnumSet.of(Goal.Flag.MOVE)
            );

            this.nextSearchTick = getLevel().getGameTime()
                    + (emergencyMode
                    ? 0L
                    : MIN_SEARCH_DELAY
                    + villager.getRandom().nextInt(RANDOM_SEARCH_DELAY));
        }
        private DisposalSite findFluidDisposalSite(
                ServerLevel level,
                BlockPos fluidPosition,
                double maxDistance
        ) {
            for (int height = 2; height <= MAX_FLUID_PIT_DEPTH + 1; height++) {
                BlockPos standingPosition = fluidPosition.above(height);

                // The vertical column must remain open.
                boolean openColumn = true;

                for (int y = 1; y <= height; y++) {
                    if (!level.getBlockState(fluidPosition.above(y)).isAir()) {
                        openColumn = false;
                        break;
                    }
                }

                if (!openColumn) {
                    break;
                }

                for (Direction direction : HORIZONTAL_DIRECTIONS) {
                    BlockPos approachPosition = standingPosition.relative(direction);

                    if (!isValidApproach(level, approachPosition)) {
                        continue;
                    }

                    double distance = villager.distanceToSqr(
                            Vec3.atCenterOf(approachPosition)
                    );

                    if (distance >= maxDistance) {
                        continue;
                    }

                    Path candidatePath = villager.getNavigation().createPath(
                            approachPosition,
                            0
                    );

                    if (candidatePath == null || !candidatePath.canReach()) {
                        continue;
                    }

                    return new DisposalSite(
                            fluidPosition,
                            approachPosition,
                            candidatePath
                    );
                }
            }

            return null;
        }
        @Override
        public boolean canUse() {
            if (emergencyMode) {
                return villager.isAlive()
                        && isUrgent()
                        && !villager.isSleeping()
                        && !villager.getBrain().isActive(Activity.REST);
            }

            long gameTime = getLevel().getGameTime();

            if (gameTime < nextSearchTick
                    || villager.isBaby()
                    || !villager.isAlive()
                    || villager.getTarget() != null
                    || isUrgent()
                    || VillagerHunger.isSleepTime(villager)) {
                return false;
            }

            nextSearchTick = gameTime
                    + MIN_SEARCH_DELAY
                    + villager.getRandom().nextInt(RANDOM_SEARCH_DELAY);

            Item candidate = findDiscardableItem();

            if (candidate == null || hasNearbyBuyer(candidate)) {
                return false;
            }

            DisposalSite site = findDisposalSite();

            if (site == null) {
                return false;
            }

            item = candidate;
            target = site.target();
            approach = site.approach();
            path = site.path();

            return true;
        }

        @Override
        public void start() {
            finished = false;
            disposed = false;
            startedAt = getLevel().getGameTime();

            if (emergencyMode) {
                villager.getNavigation().stop();
                nextSearchTick = startedAt;
                return;
            }

            if (path == null
                    || !villager.getNavigation().moveTo(path, WALK_SPEED)) {
                finished = true;
            }
        }

        @Override
        public boolean canContinueToUse() {
            if (emergencyMode) {
                return villager.isAlive()
                        && isUrgent()
                        && !villager.isSleeping()
                        && !villager.getBrain().isActive(Activity.REST);
            }

            if (finished
                    || !villager.isAlive()
                    || VillagerHunger.isSleepTime(villager)) {
                return false;
            }

            if (hasArrived()) {
                return true;
            }

            return !villager.getNavigation().isDone()
                    && getLevel().getGameTime() - startedAt < MAX_TRAVEL_TIME;
        }

        @Override
        public void tick() {
            if (emergencyMode) {
                if (villager.isSleeping()
                        || villager.getBrain().isActive(Activity.REST)) {
                    villager.getNavigation().stop();
                    clearDisposalTarget();
                    return;
                }

                tickEmergency();
                return;
            }

            if (VillagerHunger.isSleepTime(villager)) {
                villager.getNavigation().stop();
                finished = true;
                return;
            }

            if (hasArrived()) {
                villager.getNavigation().stop();

                if (!disposed) {
                    throwItems();
                }

                finished = true;
                return;
            }

            if (villager.getNavigation().isDone()
                    || getLevel().getGameTime() - startedAt >= MAX_TRAVEL_TIME) {
                finished = true;
            }
        }

        @Override
        public void stop() {
            villager.getNavigation().stop();

            if (!emergencyMode && !disposed) {
                nextSearchTick = getLevel().getGameTime()
                        + MIN_SEARCH_DELAY
                        + villager.getRandom().nextInt(RANDOM_SEARCH_DELAY);
            }

            clearDisposalTarget();
            finished = true;
        }

        @Override
        public boolean requiresUpdateEveryTick() {
            return true;
        }

        private void tickEmergency() {
            long gameTime = getLevel().getGameTime();

            if (path != null) {
                if (hasArrived()) {
                    villager.getNavigation().stop();
                    throwItems();
                    clearDisposalTarget();
                    nextSearchTick = gameTime + DISPOSAL_COOLDOWN;
                    return;
                }

                if (villager.getNavigation().isDone()
                        || gameTime - startedAt >= MAX_TRAVEL_TIME) {
                    villager.getNavigation().stop();
                    clearDisposalTarget();
                    nextSearchTick = gameTime + MIN_SEARCH_DELAY;
                }

                return;
            }

            if (gameTime < nextSearchTick || !isInventoryFull()) {
                return;
            }

            nextSearchTick = gameTime + MIN_SEARCH_DELAY;

            Item candidate = findDiscardableItem();

            if (candidate == null) {
                return;
            }

            DisposalSite site = findDisposalSite();

            if (site == null) {
                return;
            }

            item = candidate;
            target = site.target();
            approach = site.approach();
            path = site.path();
            startedAt = gameTime;

            if (!villager.getNavigation().moveTo(path, WALK_SPEED)) {
                villager.getNavigation().stop();
                clearDisposalTarget();
            }
        }

        private boolean isUrgent() {
            return VillagerHunger.getHunger(villager)
                    <= VillagerHunger.URGENT_THRESHOLD;
        }

        private boolean isInventoryFull() {
            var inventory = villager.getInventory();

            for (int slot = 0; slot < inventory.getContainerSize(); slot++) {
                if (inventory.getItem(slot).isEmpty()) {
                    return false;
                }
            }

            return true;
        }

        private boolean hasArrived() {
            return approach != null
                    && villager.distanceToSqr(Vec3.atCenterOf(approach))
                    <= ARRIVAL_RANGE_SQUARED;
        }

        private void throwItems() {
            if (item == null
                    || target == null
                    || (!emergencyMode && hasNearbyBuyer(item))) {
                return;
            }

            int slot = findDiscardableSlot(item);

            if (slot < 0) {
                return;
            }

            var inventory = villager.getInventory();
            ItemStack stack = inventory.getItem(slot);

            if (stack.isEmpty()
                    || VillagerHunger.shouldPreserveFood(villager, stack)) {
                return;
            }

            ItemStack thrown;

            if (emergencyMode) {
                thrown = stack.copy();
                inventory.setItem(slot, ItemStack.EMPTY);
            } else {
                thrown = stack.split(16);

                if (stack.isEmpty()) {
                    inventory.setItem(slot, ItemStack.EMPTY);
                }
            }

            if (thrown.isEmpty()) {
                return;
            }

            ItemEntity itemEntity = villager.spawnAtLocation(
                    getLevel(),
                    thrown
            );

            if (itemEntity == null) {
                if (emergencyMode) {
                    inventory.setItem(slot, thrown);
                } else {
                    stack.grow(thrown.getCount());
                }

                return;
            }
            Vec3 throwOrigin = villager.getEyePosition();

            itemEntity.setPos(
                    throwOrigin.x,
                    throwOrigin.y - itemEntity.getBbHeight() * 0.5,
                    throwOrigin.z
            );
            VillagerPickupProtection.mark(itemEntity, getLevel());

            BlockPos edge = target.above();

            Vec3 destination = new Vec3(
                    edge.getX() + 0.5,
                    edge.getY() + 0.3,
                    edge.getZ() + 0.5
            );

            itemEntity.setDeltaMovement(
                    calculateThrowVelocity(
                            itemEntity.position(),
                            destination
                    )
            );

            disposed = true;
            nextSearchTick = getLevel().getGameTime() + DISPOSAL_COOLDOWN;
        }

        private Vec3 calculateThrowVelocity(
                Vec3 start,
                Vec3 destination
        ) {
            double horizontalFactor = 0.0;

            double baseVerticalDisplacement = 0.0;
            double unitVerticalDisplacement = 0.0;

            double baseVerticalVelocity = 0.0;
            double unitVerticalVelocity = 1.0;

            double horizontalDrag = 1.0;

            for (int tick = 0; tick < THROW_FLIGHT_TICKS; tick++) {
                baseVerticalVelocity -= ITEM_GRAVITY;
                unitVerticalVelocity -= ITEM_GRAVITY;

                baseVerticalDisplacement += baseVerticalVelocity;
                unitVerticalDisplacement += unitVerticalVelocity;

                horizontalFactor += horizontalDrag;

                baseVerticalVelocity *= ITEM_AIR_DRAG;
                unitVerticalVelocity *= ITEM_AIR_DRAG;

                horizontalDrag *= ITEM_AIR_DRAG;
            }

            double verticalFactor =
                    unitVerticalDisplacement - baseVerticalDisplacement;

            return new Vec3(
                    (destination.x - start.x) / horizontalFactor,
                    (destination.y - start.y - baseVerticalDisplacement)
                            / verticalFactor,
                    (destination.z - start.z) / horizontalFactor
            );
        }

        private Item findDiscardableItem() {
            for (ItemStack stack : villager.getInventory().getItems()) {
                if (!stack.isEmpty()
                        && stack.is(VILLAGER_DISCARDS)
                        && !VillagerHunger.shouldPreserveFood(villager, stack)) {
                    return stack.getItem();
                }
            }

            return null;
        }

        private int findDiscardableSlot(Item item) {
            var inventory = villager.getInventory();

            for (int slot = 0; slot < inventory.getContainerSize(); slot++) {
                ItemStack stack = inventory.getItem(slot);

                if (!stack.isEmpty()
                        && stack.is(item)
                        && !VillagerHunger.shouldPreserveFood(villager, stack)) {
                    return slot;
                }
            }

            return -1;
        }

        private boolean hasNearbyBuyer(Item item) {
            ServerLevel level = getLevel();
            AABB searchBox = villager.getBoundingBox().inflate(3.0);

            for (Villager buyer : level.getEntitiesOfClass(
                    Villager.class,
                    searchBox
            )) {
                if (buyer == villager) {
                    continue;
                }

                for (MerchantOffer offer : buyer.getOffers()) {
                    ItemStack result = offer.getResult();
                    ItemStack costA = offer.getBaseCostA();
                    ItemStack costB = offer.getCostB();

                    if (!offer.isOutOfStock()
                            && result.is(item)
                            && VillagerAppeal.isTradeable(result)
                            && VillagerAppeal.isTradeable(costA)
                            && (costB.isEmpty()
                            || VillagerAppeal.isTradeable(costB))
                            && VillagerAppeal.getBuyAppeal(buyer, result) > 0.0F) {
                        return true;
                    }
                }
            }

            return false;
        }

        private DisposalSite findDisposalSite() {
            ServerLevel level = getLevel();
            BlockPos origin = villager.blockPosition();

            DisposalSite closest = null;
            double closestDistance = SEARCH_RANGE * SEARCH_RANGE;

            for (BlockPos pos : BlockPos.betweenClosed(
                    origin.offset(-10, -4, -10),
                    origin.offset(10, 4, 10)
            )) {
                FluidState fluid = level.getFluidState(pos);

                boolean fluidSite = fluid.isSource()
                        && (fluid.getType() == Fluids.WATER
                        || fluid.getType() == Fluids.LAVA);

                boolean holeSite = isEnclosedHole(level, pos);
                boolean cliffSite = isLargeCliff(level, pos);

                if (!fluidSite && !holeSite && !cliffSite) {
                    continue;
                }

                BlockPos disposalTarget = pos.immutable();

                if (fluidSite) {
                    DisposalSite fluidDisposal = findFluidDisposalSite(
                            level,
                            disposalTarget,
                            closestDistance
                    );

                    if (fluidDisposal != null) {
                        double distance = villager.distanceToSqr(
                                Vec3.atCenterOf(fluidDisposal.approach())
                        );

                        if (distance < closestDistance) {
                            closestDistance = distance;
                            closest = fluidDisposal;
                        }
                    }

                    continue;
                }

                for (Direction direction : HORIZONTAL_DIRECTIONS) {
                    BlockPos approachPosition = disposalTarget.relative(direction);

                    if (!isValidApproach(level, approachPosition)) {
                        continue;
                    }

                    double distance = villager.distanceToSqr(
                            Vec3.atCenterOf(approachPosition)
                    );

                    if (distance >= closestDistance) {
                        continue;
                    }

                    Path candidatePath = villager.getNavigation().createPath(
                            approachPosition,
                            0
                    );

                    if (candidatePath == null || !candidatePath.canReach()) {
                        continue;
                    }

                    closestDistance = distance;
                    closest = new DisposalSite(
                            disposalTarget,
                            approachPosition,
                            candidatePath
                    );
                }
            }

            return closest;
        }

        private boolean isEnclosedHole(ServerLevel level, BlockPos pos) {
            if (!level.getBlockState(pos).isAir()) {
                return false;
            }

            BlockPos opening = pos.below();

            for (int depth = 0; depth < MIN_HOLE_DEPTH; depth++) {
                if (!level.getBlockState(opening.below(depth)).isAir()) {
                    return false;
                }
            }

            Set<BlockPos> visited = new HashSet<>();
            ArrayDeque<BlockPos> queue = new ArrayDeque<>();

            BlockPos start = opening.immutable();

            visited.add(start);
            queue.add(start);

            while (!queue.isEmpty()) {
                BlockPos current = queue.removeFirst();

                int dx = Math.abs(current.getX() - opening.getX());
                int dz = Math.abs(current.getZ() - opening.getZ());

                if (dx >= HOLE_ENCLOSURE_RADIUS
                        || dz >= HOLE_ENCLOSURE_RADIUS) {
                    return false;
                }

                for (Direction direction : HORIZONTAL_DIRECTIONS) {
                    BlockPos next = current.relative(direction);

                    if (level.getBlockState(next).isAir()
                            && visited.add(next)) {
                        queue.addLast(next);
                    }
                }
            }

            return true;
        }

        private boolean isLargeCliff(ServerLevel level, BlockPos pos) {
            if (!level.getBlockState(pos).isAir()) {
                return false;
            }

            for (int depth = 1; depth <= MIN_CLIFF_DROP; depth++) {
                if (!level.getBlockState(pos.below(depth)).isAir()) {
                    return false;
                }
            }

            return true;
        }

        private boolean isValidApproach(
                ServerLevel level,
                BlockPos pos
        ) {
            return level.getBlockState(pos).isAir()
                    && level.getBlockState(pos.above()).isAir()
                    && !level.getBlockState(pos.below()).isAir()
                    && level.getFluidState(pos).isEmpty();
        }

        private void clearDisposalTarget() {
            item = null;
            target = null;
            approach = null;
            path = null;
        }

        private ServerLevel getLevel() {
            return (ServerLevel) villager.level();
        }
    }

    private static final class UrgentHungerGoal extends DiscardJunkGoal {
        private UrgentHungerGoal(Villager villager) {
            super(villager, true);
        }
    }

    private record DisposalSite(
            BlockPos target,
            BlockPos approach,
            Path path
    ) {
    }
}
