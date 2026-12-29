package dev.villagereconomy.storage;
import net.minecraft.core.component.DataComponentPatch;
import net.minecraft.core.component.DataComponents;
import com.mojang.serialization.Codec;
import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry;
import net.fabricmc.fabric.api.attachment.v1.AttachmentType;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.TagKey;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import dev.villagereconomy.trading.VillagerHunger;
import net.minecraft.network.chat.Component;
import java.util.EnumSet;
import java.util.List;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.context.DirectionalPlaceContext;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.context.DirectionalPlaceContext;
public final class VillagerStorageManagement {
    private static final AttachmentType<Boolean> STORAGE_TRANSFER =
            AttachmentRegistry.createPersistent(
                    Identifier.fromNamespaceAndPath(
                            "villager_economy",
                            "storage_transfer"
                    ),
                    Codec.BOOL
            );

    private static final TagKey<Item> VILLAGER_DISCARDS =
            TagKey.create(
                    Registries.ITEM,
                    Identifier.fromNamespaceAndPath(
                            "villager_economy",
                            "villager_discards"
                    )
            );

    private static final Component STORAGE_CHEST_NAME =
            Component.translatable(
                    "container.villager_economy.village_storage"
            );
    private static final long PLACEMENT_HOLD_TICKS = 60L;
    private static final int GOAL_PRIORITY = 13;

    private static final long SEARCH_INTERVAL = 100L;
    private static final long ACTION_COOLDOWN = 40L;
    private static final long MAX_TRAVEL_TIME = 400L;

    private static final double DONATION_RANGE = 24.0;
    private static final double ITEM_SEARCH_RANGE = 14.0;
    private static final int CHEST_SEARCH_RADIUS = 16;
    private static final int CHEST_PLACEMENT_RADIUS = 8;

    private static final double ARRIVAL_RANGE_SQUARED = 4.0;
    private static final double WALK_SPEED = 0.6;

    private static final Direction[] HORIZONTAL_DIRECTIONS = {
            Direction.NORTH,
            Direction.SOUTH,
            Direction.EAST,
            Direction.WEST
    };

    private VillagerStorageManagement() {
    }

    public static void initialize() {
        ServerEntityEvents.ENTITY_LOAD.register((entity, level) -> {
            if (entity instanceof Villager villager) {
                villager.goalSelector.addGoal(
                        GOAL_PRIORITY,
                        new StorekeeperGoal(villager)
                );
            }
        });
    }

    public static boolean isStorageItem(ItemStack stack) {
        return !stack.isEmpty()
                && !stack.is(Items.CHEST)
                && !stack.is(VILLAGER_DISCARDS)
                && !VillagerHunger.isFood(stack);
    }

    public static void registerStorageChest(
            ServerLevel level,
            BlockPos pos
    ) {
        if (!(level.getBlockEntity(pos) instanceof ChestBlockEntity chest)) {
            return;
        }

        BlockState state = level.getBlockState(pos);

        chest.applyComponents(
                chest.components(),
                DataComponentPatch.builder()
                        .set(DataComponents.CUSTOM_NAME, STORAGE_CHEST_NAME)
                        .build()
        );
        chest.setChanged();

        level.sendBlockUpdated(
                pos,
                state,
                state,
                3
        );
    }

    public static boolean sendToStorekeeper(
            Villager donor,
            int inventorySlot,
            int count
    ) {
        if (!(donor.level() instanceof ServerLevel level)
                || !donor.isAlive()
                || donor.getVillagerData().profession()
                .is(VillagerStorageProfession.STOREKEEPER)
                || count <= 0) {
            return false;
        }

        var inventory = donor.getInventory();

        if (inventorySlot < 0
                || inventorySlot >= inventory.getContainerSize()) {
            return false;
        }

        ItemStack source = inventory.getItem(inventorySlot);

        if (!isStorageItem(source)) {
            return false;
        }

        List<Villager> candidates = level.getEntitiesOfClass(
                Villager.class,
                donor.getBoundingBox().inflate(
                        DONATION_RANGE,
                        8.0,
                        DONATION_RANGE
                ),
                candidate -> candidate != donor
                        && candidate.isAlive()
                        && !candidate.isBaby()
                        && candidate.getVillagerData().profession()
                        .is(VillagerStorageProfession.STOREKEEPER)
                        && VillagerHunger.isWorkTime(candidate)
        );

        Villager nearest = null;
        double nearestDistance = Double.MAX_VALUE;

        for (Villager candidate : candidates) {
            double distance = donor.distanceToSqr(candidate);

            if (distance < nearestDistance) {
                nearest = candidate;
                nearestDistance = distance;
            }
        }

        if (nearest == null) {
            return false;
        }

        ItemStack offered = source.split(
                Math.min(count, source.getCount())
        );

        boolean sourceEmpty = source.isEmpty();

        if (sourceEmpty) {
            inventory.setItem(inventorySlot, ItemStack.EMPTY);
        }

        ItemEntity itemEntity = donor.spawnAtLocation(
                level,
                offered
        );

        if (itemEntity == null) {
            if (sourceEmpty) {
                inventory.setItem(inventorySlot, offered);
            } else {
                source.grow(offered.getCount());
            }

            return false;
        }

        itemEntity.setThrower(donor);
        itemEntity.setAttached(STORAGE_TRANSFER, true);

        Vec3 direction = nearest.position()
                .subtract(itemEntity.position());

        if (direction.lengthSqr() > 0.0001) {
            direction = direction.normalize();
        }

        itemEntity.setDeltaMovement(
                direction.scale(0.28)
                        .add(0.0, 0.16, 0.0)
        );

        return true;
    }

    private static boolean isStorageChest(ChestBlockEntity chest) {
        return STORAGE_CHEST_NAME.equals(chest.getCustomName());
    }

    private static boolean isStorageChestAt(
            ServerLevel level,
            BlockPos pos
    ) {
        return level.getBlockEntity(pos) instanceof ChestBlockEntity chest
                && isStorageChest(chest);
    }

    private static BlockPos findNearestStorageChest(
            ServerLevel level,
            BlockPos origin,
            ItemStack required
    ) {
        BlockPos closest = null;
        double closestDistance = Double.MAX_VALUE;

        for (BlockPos mutablePos : BlockPos.betweenClosed(
                origin.offset(
                        -CHEST_SEARCH_RADIUS,
                        -4,
                        -CHEST_SEARCH_RADIUS
                ),
                origin.offset(
                        CHEST_SEARCH_RADIUS,
                        4,
                        CHEST_SEARCH_RADIUS
                )
        )) {
            BlockPos pos = mutablePos.immutable();

            if (!(level.getBlockEntity(pos) instanceof ChestBlockEntity chest)
                    || !isStorageChest(chest)
                    || !hasSpace(chest, required)) {
                continue;
            }

            double distance = origin.distSqr(pos);

            if (distance < closestDistance) {
                closest = pos;
                closestDistance = distance;
            }
        }

        return closest;
    }

    private static boolean hasSpace(
            ChestBlockEntity chest,
            ItemStack required
    ) {
        for (int slot = 0; slot < chest.getContainerSize(); slot++) {
            ItemStack existing = chest.getItem(slot);

            if (existing.isEmpty()) {
                return true;
            }

            if (required != null
                    && ItemStack.isSameItemSameComponents(
                    existing,
                    required
            )
                    && existing.getCount()
                    < Math.min(
                    existing.getMaxStackSize(),
                    chest.getMaxStackSize()
            )) {
                return true;
            }
        }

        return false;
    }

    private static ItemStack insertIntoChest(
            ChestBlockEntity chest,
            ItemStack offered
    ) {
        ItemStack remaining = offered.copy();

        for (int slot = 0;
             slot < chest.getContainerSize() && !remaining.isEmpty();
             slot++) {

            ItemStack existing = chest.getItem(slot);

            if (!existing.isEmpty()
                    && !ItemStack.isSameItemSameComponents(
                    existing,
                    remaining
            )) {
                continue;
            }

            int maximum = Math.min(
                    remaining.getMaxStackSize(),
                    chest.getMaxStackSize()
            );

            int currentCount = existing.isEmpty()
                    ? 0
                    : existing.getCount();

            int space = maximum - currentCount;

            if (space <= 0) {
                continue;
            }

            int moved = Math.min(
                    space,
                    remaining.getCount()
            );

            if (existing.isEmpty()) {
                chest.setItem(
                        slot,
                        remaining.copyWithCount(moved)
                );
            } else {
                ItemStack updated = existing.copy();
                updated.grow(moved);
                chest.setItem(slot, updated);
            }

            remaining.shrink(moved);
        }

        if (remaining.getCount() != offered.getCount()) {
            chest.setChanged();
        }

        return remaining;
    }

    private static final class StorekeeperGoal extends Goal {
        private final Villager villager;

        private Task task;

        private ItemEntity itemTarget;

        private BlockPos chestPosition;
        private BlockPos destination;
        private BlockPos placementPosition;

        private Direction placementFacing;
        private Path path;

        private long nextSearchTick;
        private long startedAt;

        private boolean finished;
        private boolean holdingPlacementChest;
        private long placementStartedAt;

        private ItemStack placementChestStack = ItemStack.EMPTY;
        private ItemStack placementChestRefund = ItemStack.EMPTY;
        private ItemStack previousMainHand = ItemStack.EMPTY;
        private long placementWaitStartedAt = -1L;
        private StorekeeperGoal(Villager villager) {
            this.villager = villager;

            this.setFlags(EnumSet.of(Goal.Flag.MOVE));

            this.nextSearchTick = getLevel().getGameTime()
                    + 20L
                    + villager.getRandom().nextInt(80);
        }

        @Override
        public boolean canUse() {
            if (!villager.isAlive()
                    || villager.isBaby()
                    || !isStorekeeper()
                    || !VillagerHunger.isWorkTime(villager)
                    || villager.getTarget() != null
                    || villager.isUsingItem()
                    || !villager.getMainHandItem().isEmpty()) {
                return false;
            }

            long gameTime = getLevel().getGameTime();

            if (gameTime < nextSearchTick) {
                return false;
            }

            nextSearchTick = gameTime + SEARCH_INTERVAL;

            return findTask();
        }

        @Override
        public void start() {
            finished = false;
            startedAt = getLevel().getGameTime();

            if (task == Task.PLACE && !takeChestForPlacement()) {
                finish(false);
                return;
            }

            if (path != null
                    && !villager.getNavigation().moveTo(path, WALK_SPEED)) {
                returnPlacementChest();
                finish(false);
            }
        }

        @Override
        public boolean canContinueToUse() {
            if (!villager.isAlive()
                    || !isStorekeeper()
                    || !VillagerHunger.isWorkTime(villager)
                    || finished
                    || task == null) {
                return false;
            }

            if (task == Task.COLLECT
                    && (itemTarget == null
                    || itemTarget.isRemoved()
                    || !Boolean.TRUE.equals(
                    itemTarget.getAttached(STORAGE_TRANSFER)
            ))) {
                return false;
            }

            if (task == Task.DEPOSIT
                    && (chestPosition == null
                    || !isStorageChestAt(getLevel(), chestPosition))) {
                return false;
            }

            if (task == Task.PLACE
                    && (placementPosition == null
                    || placementFacing == null
                    || !canPlaceAt(placementPosition, placementFacing))) {
                return false;
            }

            if (hasArrived()) {
                return true;
            }

            return !villager.getNavigation().isDone()
                    && getLevel().getGameTime() - startedAt
                    < MAX_TRAVEL_TIME;
        }

        @Override
        public void tick() {
            long gameTime = getLevel().getGameTime();

            if (!VillagerHunger.isWorkTime(villager)
                    || !isStorekeeper()) {
                villager.getNavigation().stop();
                finish(false);
                return;
            }

            if (task == Task.COLLECT) {
                if (itemTarget == null || itemTarget.isRemoved()) {
                    finish(false);
                    return;
                }

                villager.getLookControl().setLookAt(
                        itemTarget,
                        30.0F,
                        30.0F
                );
            }

            if (hasArrived()) {
                villager.getNavigation().stop();

                if (task == Task.PLACE) {
                    villager.getLookControl().setLookAt(
                            placementPosition.getX() + 0.5,
                            placementPosition.getY() + 0.5,
                            placementPosition.getZ() + 0.5,
                            30.0F,
                            30.0F
                    );

                    if (placementWaitStartedAt < 0L) {
                        placementWaitStartedAt = gameTime;
                    }

                    if (gameTime - placementWaitStartedAt < 60L) {
                        return;
                    }

                    finish(placeStorageChest());
                    return;
                }

                boolean success = switch (task) {
                    case COLLECT -> collectDonation();
                    case DEPOSIT -> depositInventory();
                    case PLACE -> false;
                };

                finish(success);
                return;
            }

            if (villager.getNavigation().isDone()
                    || gameTime - startedAt >= MAX_TRAVEL_TIME) {
                finish(false);
            }
        }

        @Override
        public void stop() {
            villager.getNavigation().stop();

            returnPlacementChest();

            task = null;
            itemTarget = null;
            chestPosition = null;
            destination = null;
            placementPosition = null;
            placementFacing = null;
            path = null;

            placementWaitStartedAt = -1L;
            finished = true;
        }

        @Override
        public boolean requiresUpdateEveryTick() {
            return true;
        }

        private boolean findTask() {
            if (prepareDepositTask()) {
                return true;
            }

            int chestSlot = findChestSlot();

            if (hasStorableInventory()) {
                return chestSlot >= 0 && preparePlacementTask();
            }

            ItemEntity donation = findDonation();

            if (donation != null) {
                BlockPos storage = findNearestStorageChest(
                        getLevel(),
                        villager.blockPosition(),
                        donation.getItem()
                );

                if (storage != null) {
                    Path candidatePath = null;

                    if (villager.distanceToSqr(donation)
                            > ARRIVAL_RANGE_SQUARED) {
                        candidatePath = villager.getNavigation()
                                .createPath(donation, 0);

                        if (candidatePath == null
                                || !candidatePath.canReach()) {
                            return false;
                        }
                    }

                    task = Task.COLLECT;
                    itemTarget = donation;
                    chestPosition = storage;
                    path = candidatePath;

                    return true;
                }

                return chestSlot >= 0 && preparePlacementTask();
            }

            if (findNearestStorageChest(
                    getLevel(),
                    villager.blockPosition(),
                    null
            ) == null && chestSlot >= 0) {
                return preparePlacementTask();
            }

            return false;
        }

        private boolean prepareDepositTask() {
            var inventory = villager.getInventory();

            for (int slot = 0;
                 slot < inventory.getContainerSize();
                 slot++) {

                ItemStack stack = inventory.getItem(slot);

                if (!isStorageItem(stack)) {
                    continue;
                }

                BlockPos storage = findNearestStorageChest(
                        getLevel(),
                        villager.blockPosition(),
                        stack
                );

                if (storage == null) {
                    continue;
                }

                ApproachSite approach = findChestApproach(storage);

                if (approach == null) {
                    continue;
                }

                task = Task.DEPOSIT;
                chestPosition = storage;
                destination = approach.position();
                path = approach.path();

                return true;
            }

            return false;
        }

        private boolean preparePlacementTask() {
            if (villager.isUsingItem()
                    || !villager.getMainHandItem().isEmpty()) {
                return false;
            }

            PlacementSite site = findChestPlacement();

            if (site == null) {
                return false;
            }

            task = Task.PLACE;
            placementPosition = site.chestPosition();
            placementFacing = site.facing();
            destination = site.approachPosition();
            path = site.path();

            placementWaitStartedAt = -1L;

            return true;
        }

        private boolean hasStorableInventory() {
            var inventory = villager.getInventory();

            for (ItemStack stack : inventory.getItems()) {
                if (isStorageItem(stack)) {
                    return true;
                }
            }

            return false;
        }
        private boolean takeChestForPlacement() {
            if (holdingPlacementChest
                    || villager.isUsingItem()
                    || !villager.getMainHandItem().isEmpty()) {
                return false;
            }

            int chestSlot = findChestSlot();

            if (chestSlot < 0) {
                return false;
            }

            var inventory = villager.getInventory();

            ItemStack chest = inventory.removeItem(chestSlot, 1);

            if (chest.isEmpty()) {
                return false;
            }

            if (inventory.getItem(chestSlot).isEmpty()) {
                inventory.setItem(chestSlot, ItemStack.EMPTY);
            }

            villager.setItemSlot(
                    EquipmentSlot.MAINHAND,
                    chest
            );

            holdingPlacementChest = true;
            placementWaitStartedAt = -1L;

            return true;
        }

        private void returnPlacementChest() {
            if (!holdingPlacementChest) {
                return;
            }

            ItemStack held = villager.getMainHandItem().copy();

            villager.setItemSlot(
                    EquipmentSlot.MAINHAND,
                    ItemStack.EMPTY
            );

            holdingPlacementChest = false;

            if (held.isEmpty()) {
                return;
            }

            ItemStack remaining = villager.getInventory().addItem(held);

            if (!remaining.isEmpty()) {
                villager.spawnAtLocation(getLevel(), remaining);
            }
        }
        private int findChestSlot() {
            var inventory = villager.getInventory();

            for (int slot = 0;
                 slot < inventory.getContainerSize();
                 slot++) {
                if (inventory.getItem(slot).is(Items.CHEST)) {
                    return slot;
                }
            }

            return -1;
        }

        private ItemEntity findDonation() {
            AABB searchBox = villager.getBoundingBox().inflate(
                    ITEM_SEARCH_RANGE,
                    5.0,
                    ITEM_SEARCH_RANGE
            );

            ItemEntity closest = null;
            double closestDistance = Double.MAX_VALUE;

            for (ItemEntity candidate : getLevel().getEntitiesOfClass(
                    ItemEntity.class,
                    searchBox
            )) {
                if (candidate.isRemoved()
                        || !Boolean.TRUE.equals(
                        candidate.getAttached(STORAGE_TRANSFER)
                )
                        || !isStorageItem(candidate.getItem())
                        || !canAcceptItem(candidate.getItem())) {
                    continue;
                }

                double distance = villager.distanceToSqr(candidate);

                if (distance < closestDistance) {
                    closest = candidate;
                    closestDistance = distance;
                }
            }

            return closest;
        }

        private boolean canAcceptItem(ItemStack stack) {
            var inventory = villager.getInventory();

            SimpleContainer simulated = new SimpleContainer(
                    inventory.getContainerSize()
            );

            for (int slot = 0;
                 slot < inventory.getContainerSize();
                 slot++) {
                simulated.setItem(
                        slot,
                        inventory.getItem(slot).copy()
                );
            }

            ItemStack remaining = simulated.addItem(stack.copy());

            return remaining.getCount() < stack.getCount();
        }

        private ApproachSite findChestApproach(BlockPos chestPos) {
            ApproachSite closest = null;
            double closestDistance = Double.MAX_VALUE;

            for (Direction direction : HORIZONTAL_DIRECTIONS) {
                BlockPos approach = chestPos.relative(direction);

                if (!isWalkablePosition(approach)) {
                    continue;
                }

                double distance = villager.distanceToSqr(
                        Vec3.atCenterOf(approach)
                );

                Path candidatePath = null;

                if (distance > ARRIVAL_RANGE_SQUARED) {
                    candidatePath = villager.getNavigation()
                            .createPath(approach, 0);

                    if (candidatePath == null
                            || !candidatePath.canReach()) {
                        continue;
                    }
                }

                if (distance < closestDistance) {
                    closest = new ApproachSite(
                            approach,
                            candidatePath
                    );
                    closestDistance = distance;
                }
            }

            return closest;
        }

        private PlacementSite findChestPlacement() {
            BlockPos origin = villager.blockPosition();

            PlacementSite closest = null;
            double closestDistance = Double.MAX_VALUE;

            for (BlockPos mutablePos : BlockPos.betweenClosed(
                    origin.offset(
                            -CHEST_PLACEMENT_RADIUS,
                            -3,
                            -CHEST_PLACEMENT_RADIUS
                    ),
                    origin.offset(
                            CHEST_PLACEMENT_RADIUS,
                            3,
                            CHEST_PLACEMENT_RADIUS
                    )
            )) {
                BlockPos chestPos = mutablePos.immutable();

                for (Direction wallDirection : HORIZONTAL_DIRECTIONS) {
                    Direction facing = wallDirection.getOpposite();

                    if (!canPlaceAt(chestPos, facing)) {
                        continue;
                    }

                    BlockPos approach = chestPos.relative(facing);

                    if (!isWalkablePosition(approach)) {
                        continue;
                    }

                    double distance = villager.distanceToSqr(
                            Vec3.atCenterOf(approach)
                    );

                    Path candidatePath = null;

                    if (distance > ARRIVAL_RANGE_SQUARED) {
                        candidatePath = villager.getNavigation()
                                .createPath(approach, 0);

                        if (candidatePath == null
                                || !candidatePath.canReach()) {
                            continue;
                        }
                    }

                    if (distance < closestDistance) {
                        closest = new PlacementSite(
                                chestPos,
                                approach,
                                facing,
                                candidatePath
                        );
                        closestDistance = distance;
                    }
                }
            }

            return closest;
        }

        private boolean canPlaceAt(
                BlockPos pos,
                Direction facing
        ) {
            ServerLevel level = getLevel();

            BlockPos below = pos.below();
            BlockPos wall = pos.relative(facing.getOpposite());

            return level.getBlockState(pos).isAir()
                    && level.getBlockState(pos.above()).isAir()
                    && level.getBlockState(below).isSolidRender()
                    && level.getBlockState(wall).isSolidRender()
                    && level.noCollision(
                    villager,
                    new AABB(pos)
            );
        }

        private boolean isWalkablePosition(BlockPos pos) {
            ServerLevel level = getLevel();
            BlockPos below = pos.below();

            return level.getBlockState(pos).isAir()
                    && level.getBlockState(pos.above()).isAir()
                    && level.getBlockState(below).isSolidRender();
        }

        private boolean hasArrived() {
            if (task == Task.COLLECT) {
                return itemTarget != null
                        && villager.distanceToSqr(itemTarget)
                        <= ARRIVAL_RANGE_SQUARED;
            }

            return destination != null
                    && villager.distanceToSqr(
                    Vec3.atCenterOf(destination)
            ) <= ARRIVAL_RANGE_SQUARED;
        }

        private boolean collectDonation() {
            if (itemTarget == null
                    || itemTarget.isRemoved()
                    || !Boolean.TRUE.equals(
                    itemTarget.getAttached(STORAGE_TRANSFER)
            )) {
                return false;
            }

            ItemStack offered = itemTarget.getItem().copy();
            ItemStack remaining = villager.getInventory().addItem(
                    offered
            );

            int moved = offered.getCount() - remaining.getCount();

            if (moved <= 0) {
                return false;
            }

            if (remaining.isEmpty()) {
                itemTarget.discard();
            } else {
                itemTarget.setItem(remaining);
            }

            return true;
        }

        private boolean depositInventory() {
            if (chestPosition == null
                    || !(getLevel().getBlockEntity(chestPosition)
                    instanceof ChestBlockEntity chest)
                    || !isStorageChest(chest)) {
                return false;
            }

            var inventory = villager.getInventory();
            boolean deposited = false;

            for (int slot = 0;
                 slot < inventory.getContainerSize();
                 slot++) {

                ItemStack source = inventory.getItem(slot);

                if (!isStorageItem(source)) {
                    continue;
                }

                ItemStack remaining = insertIntoChest(
                        chest,
                        source
                );

                int moved = source.getCount()
                        - remaining.getCount();

                if (moved <= 0) {
                    continue;
                }

                source.shrink(moved);

                if (source.isEmpty()) {
                    inventory.setItem(slot, ItemStack.EMPTY);
                }

                deposited = true;
            }

            return deposited;
        }

        private boolean placeStorageChest() {
            if (!holdingPlacementChest
                    || placementPosition == null
                    || placementFacing == null
                    || !villager.getMainHandItem().is(Items.CHEST)
                    || !canPlaceAt(
                    placementPosition,
                    placementFacing
            )) {
                return false;
            }

            ServerLevel level = getLevel();
            ItemStack chestItem = villager.getMainHandItem();
            int originalCount = chestItem.getCount();

            DirectionalPlaceContext context =
                    new DirectionalPlaceContext(
                            level,
                            placementPosition,
                            placementFacing.getOpposite(),
                            chestItem,
                            Direction.UP
                    );

            InteractionResult result =
                    ((BlockItem) Items.CHEST).place(context);

            if (!result.consumesAction()) {
                return false;
            }

            if (!(level.getBlockEntity(placementPosition)
                    instanceof ChestBlockEntity)) {
                return false;
            }

            if (chestItem.getCount() == originalCount) {
                chestItem.shrink(1);
            }

            if (chestItem.isEmpty()) {
                villager.setItemSlot(
                        EquipmentSlot.MAINHAND,
                        ItemStack.EMPTY
                );

                holdingPlacementChest = false;
            }

            registerStorageChest(
                    level,
                    placementPosition
            );

            return true;
        }

        private void finish(boolean success) {
            if (holdingPlacementChest) {
                restorePlacementChest(!success);
            }

            finished = true;

            nextSearchTick = getLevel().getGameTime()
                    + (success ? ACTION_COOLDOWN : SEARCH_INTERVAL);
        }

        private boolean isStorekeeper() {
            return villager.getVillagerData()
                    .profession()
                    .is(VillagerStorageProfession.STOREKEEPER);
        }
        private boolean beginChestPlacement() {
            if (placementPosition == null
                    || placementFacing == null
                    || !canPlaceAt(placementPosition, placementFacing)) {
                return false;
            }

            int chestSlot = findChestSlot();

            if (chestSlot < 0) {
                return false;
            }

            ItemStack chestItem = villager.getInventory().removeItem(
                    chestSlot,
                    1
            );

            if (chestItem.isEmpty()) {
                return false;
            }

            previousMainHand = villager.getMainHandItem().copy();

            placementChestStack = chestItem;
            placementChestRefund = chestItem.copy();

            villager.setItemInHand(
                    InteractionHand.MAIN_HAND,
                    placementChestStack
            );

            holdingPlacementChest = true;
            placementStartedAt = getLevel().getGameTime();

            villager.getLookControl().setLookAt(
                    Vec3.atCenterOf(placementPosition)
            );

            return true;
        }
        private void restorePlacementChest(boolean refund) {
            if (!holdingPlacementChest) {
                return;
            }

            if (refund && !placementChestRefund.isEmpty()) {
                ItemStack remaining = villager.getInventory().addItem(
                        placementChestRefund.copy()
                );

                if (!remaining.isEmpty()) {
                    villager.spawnAtLocation(
                            getLevel(),
                            remaining
                    );
                }
            }

            villager.setItemInHand(
                    InteractionHand.MAIN_HAND,
                    previousMainHand.copy()
            );

            placementChestStack = ItemStack.EMPTY;
            placementChestRefund = ItemStack.EMPTY;
            previousMainHand = ItemStack.EMPTY;

            holdingPlacementChest = false;
        }
        private ServerLevel getLevel() {
            return (ServerLevel) villager.level();
        }
    }

    private enum Task {
        COLLECT,
        DEPOSIT,
        PLACE
    }

    private record ApproachSite(
            BlockPos position,
            Path path
    ) {
    }

    private record PlacementSite(
            BlockPos chestPosition,
            BlockPos approachPosition,
            Direction facing,
            Path path
    ) {
    }
}