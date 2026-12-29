package dev.villagereconomy.trading;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.animal.sheep.Sheep;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.entity.npc.villager.VillagerProfession;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.phys.AABB;

import java.util.EnumSet;

public final class VillagerShepherding {
    private static final int GOAL_PRIORITY = 9;

    private static final long SEARCH_INTERVAL = 40L;
    private static final long SHEAR_COOLDOWN = 100L;
    private static final long MAX_TRAVEL_TIME = 300L;

    private static final double SEARCH_RANGE = 12.0;
    private static final double ARRIVAL_RANGE_SQUARED = 4.0;
    private static final double WALK_SPEED = 0.5;

    private VillagerShepherding() {
    }

    public static void initialize() {
        ServerEntityEvents.ENTITY_LOAD.register((entity, level) -> {
            if (entity instanceof Villager villager) {
                villager.goalSelector.addGoal(
                        GOAL_PRIORITY,
                        new ShepherdGoal(villager)
                );
            }
        });
    }

    private static final class ShepherdGoal extends Goal {
        private final Villager villager;

        private Sheep target;
        private Path path;

        private long nextSearchTick;
        private long startedAt;

        private boolean finished;

        private ShepherdGoal(Villager villager) {
            this.villager = villager;

            this.setFlags(EnumSet.of(
                    Goal.Flag.MOVE,
                    Goal.Flag.LOOK
            ));

            this.nextSearchTick = getLevel().getGameTime() + 20L;
        }

        @Override
        public boolean canUse() {
            if (!villager.isAlive()
                    || villager.isBaby()
                    || !isShepherd()
                    || !VillagerHunger.isWorkTime(villager)
                    || VillagerHunger.isEating(villager)) {
                return false;
            }

            long gameTime = getLevel().getGameTime();

            if (gameTime < nextSearchTick) {
                return false;
            }

            nextSearchTick = gameTime + SEARCH_INTERVAL;

            if (!ensureShears()) {
                return false;
            }

            target = findNearestSheep();

            return target != null && path != null;
        }

        @Override
        public void start() {
            finished = false;
            startedAt = getLevel().getGameTime();

            if (!equipShears()
                    || !villager.getNavigation().moveTo(path, WALK_SPEED)) {
                finished = true;
            }
        }

        @Override
        public boolean canContinueToUse() {
            if (!VillagerHunger.isWorkTime(villager)
                    || finished
                    || !villager.isAlive()
                    || target == null
                    || !target.isAlive()
                    || !target.readyForShearing()
                    || VillagerHunger.isEating(villager)) {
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
            if (!VillagerHunger.isWorkTime(villager) || VillagerHunger.isEating(villager)) {
                villager.getNavigation().stop();
                finished = true;
                return;
            }
            if (target == null || !target.isAlive()) {
                finished = true;
                return;
            }

            if (!target.readyForShearing()) {
                finished = true;
                return;
            }

            villager.getLookControl().setLookAt(
                    target,
                    30.0F,
                    30.0F
            );

            if (hasArrived()) {
                villager.getNavigation().stop();
                shearTarget();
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

            target = null;
            path = null;
            finished = true;

            nextSearchTick = Math.max(
                    nextSearchTick,
                    getLevel().getGameTime() + 20L
            );
        }

        @Override
        public boolean requiresUpdateEveryTick() {
            return true;
        }

        private boolean isShepherd() {
            return villager.getVillagerData()
                    .profession()
                    .is(VillagerProfession.SHEPHERD);
        }

        private Sheep findNearestSheep() {
            ServerLevel level = getLevel();

            AABB searchBox = villager.getBoundingBox().inflate(
                    SEARCH_RANGE,
                    4.0,
                    SEARCH_RANGE
            );

            Sheep closest = null;
            Path closestPath = null;
            double closestDistance = SEARCH_RANGE * SEARCH_RANGE;

            //for (Sheep sheep : level.getEntitiesOfClass(
            //        Sheep.class,
            //        searchBox,
            //        sheep -> sheep.readyForShearing()
            //                && VillagerLivestockManagement.isManagedBy(
            //                        villager,
            //                        sheep
            //                )
            //)) { // For only managed sheep being able to be sheared

            for (Sheep sheep : level.getEntitiesOfClass(
                    Sheep.class,
                    searchBox,
                    Sheep::readyForShearing
            )) { // Any sheep found will be sheared
                if (!sheep.isAlive()) {
                    continue;
                }

                double distance = villager.distanceToSqr(sheep);

                if (distance >= closestDistance) {
                    continue;
                }

                Path candidatePath = villager.getNavigation().createPath(
                        sheep,
                        0
                );

                if (candidatePath == null || !candidatePath.canReach()) {
                    continue;
                }

                closest = sheep;
                closestPath = candidatePath;
                closestDistance = distance;
            }

            path = closestPath;
            return closest;
        }

        private boolean hasArrived() {
            return target != null
                    && villager.distanceToSqr(target)
                    <= ARRIVAL_RANGE_SQUARED;
        }

        private int findShearsSlot() {
            var inventory = villager.getInventory();

            for (int slot = 0; slot < inventory.getContainerSize(); slot++) {
                if (inventory.getItem(slot).is(Items.SHEARS)) {
                    return slot;
                }
            }

            return -1;
        }

        private boolean ensureShears() {
            if (findShearsSlot() >= 0) {
                return true;
            }

            ItemStack remaining = villager.getInventory().addItem(
                    new ItemStack(Items.SHEARS)
            );

            return remaining.isEmpty();
        }

        private boolean equipShears() {
            int slot = findShearsSlot();

            if (slot < 0) {
                return false;
            }

            ItemStack shears = villager.getInventory().getItem(slot);

            villager.setItemSlot(
                    EquipmentSlot.MAINHAND,
                    shears.copy()
            );

            villager.setDropChance(EquipmentSlot.MAINHAND, 0.0F);

            return true;
        }

        private void shearTarget() {
            if (VillagerHunger.isEating(villager)) {
                return;
            }
            int slot = findShearsSlot();

            if (slot < 0 || !target.readyForShearing()) {
                return;
            }

            var inventory = villager.getInventory();
            ItemStack shears = inventory.getItem(slot);

            target.shear(
                    getLevel(),
                    SoundSource.PLAYERS,
                    shears
            );

            shears.hurtAndBreak(
                    1,
                    villager,
                    EquipmentSlot.MAINHAND
            );

            if (shears.isEmpty()) {
                inventory.setItem(slot, ItemStack.EMPTY);
                villager.setItemSlot(
                        EquipmentSlot.MAINHAND,
                        ItemStack.EMPTY
                );
            } else {
                villager.setItemSlot(
                        EquipmentSlot.MAINHAND,
                        shears.copy()
                );
            }

            nextSearchTick = getLevel().getGameTime() + SHEAR_COOLDOWN;
        }

        private ServerLevel getLevel() {
            return (ServerLevel) villager.level();
        }
    }
}