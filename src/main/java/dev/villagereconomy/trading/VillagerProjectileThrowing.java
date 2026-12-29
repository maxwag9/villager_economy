package dev.villagereconomy.trading;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.animal.chicken.Chicken;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.entity.projectile.throwableitemprojectile.Snowball;
import net.minecraft.world.entity.projectile.throwableitemprojectile.ThrownEgg;
import net.minecraft.world.entity.projectile.throwableitemprojectile.ThrowableItemProjectile;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.EntityHitResult;
import java.util.EnumSet;

public final class VillagerProjectileThrowing {
    private static final int GOAL_PRIORITY = 11;

    private static final long THROW_INTERVAL = 5L;

    private static final double TARGET_SEARCH_RADIUS = 9.0;
    private static final double TARGET_SEARCH_RADIUS_SQUARED =
            TARGET_SEARCH_RADIUS * TARGET_SEARCH_RADIUS;
    private static final float THROW_SPEED = 1.5F;
    private static final float THROW_PITCH = 8.0F;
    private static final float THROW_INACCURACY = 4.0F;
    private static final float TARGETED_THROW_INACCURACY = 0.25F;

    private static final double TARGET_ARC_COMPENSATION = 0.05;
    private static final long CHICKEN_THROW_INTERVAL = 20L * 10L;
    private static final float ZOMBIE_PROJECTILE_DAMAGE = 1.0F;
    private static final double EXTRA_ZOMBIE_KNOCKBACK = 0.4;
    private VillagerProjectileThrowing() {
    }

    public static void initialize() {
        ServerEntityEvents.ENTITY_LOAD.register((entity, level) -> {
            if (entity instanceof Villager villager) {
                villager.goalSelector.addGoal(
                        GOAL_PRIORITY,
                        new ThrowProjectilesGoal(villager)
                );
            }
        });
    }
    private static void applyZombieHitEffects(
            ThrowableItemProjectile projectile,
            EntityHitResult hitResult
    ) {
        if (!(hitResult.getEntity() instanceof Zombie zombie)
                || !(projectile.getOwner() instanceof Villager owner)
                || !(projectile.level() instanceof ServerLevel level)) {
            return;
        }

        float damage = ZOMBIE_PROJECTILE_DAMAGE
                * (zombie.isBaby() ? 3.0F : 1.0F);

        var source = level.damageSources().thrown(projectile, owner);

        if (!zombie.hurtServer(level, source, damage)) {
            return;
        }

        Vec3 knockbackDirection = projectile.position()
                .subtract(zombie.position());

        zombie.knockback(
                EXTRA_ZOMBIE_KNOCKBACK * (zombie.isBaby() ? 3.0F : 1.0F),
                knockbackDirection.x,
                knockbackDirection.z,
                source,
                damage
        );
    }
    private static final class ThrowProjectilesGoal extends Goal {
        private final Villager villager;

        private long nextThrowTick;
        private long nextChickenThrowTick;
        private ThrowProjectilesGoal(Villager villager) {
            this.villager = villager;
            this.setFlags(EnumSet.noneOf(Goal.Flag.class));
        }

        @Override
        public boolean canUse() {
            return villager.isAlive()
                    && !VillagerHunger.isSleepTime(villager)
                    && hasProjectiles();
        }

        @Override
        public boolean canContinueToUse() {
            return villager.isAlive()
                    && !VillagerHunger.isSleepTime(villager)
                    && hasProjectiles();
        }

        @Override
        public void tick() {
            if (VillagerHunger.isSleepTime(villager)) {
                return;
            }

            ServerLevel level = (ServerLevel) villager.level();
            long gameTime = level.getGameTime();

            if (gameTime < nextThrowTick) {
                return;
            }

            nextThrowTick = gameTime + THROW_INTERVAL;

            throwProjectile(level);
        }

        @Override
        public boolean requiresUpdateEveryTick() {
            return true;
        }
        private Zombie findNearbyZombie(ServerLevel level) {
            AABB searchBox = villager.getBoundingBox()
                    .inflate(TARGET_SEARCH_RADIUS);

            Zombie closest = null;
            double closestDistance = TARGET_SEARCH_RADIUS_SQUARED;

            for (Zombie zombie : level.getEntitiesOfClass(
                    Zombie.class,
                    searchBox
            )) {
                if (!zombie.isAlive()
                        || !villager.hasLineOfSight(zombie)) {
                    continue;
                }

                double distance = villager.distanceToSqr(zombie);

                if (distance < closestDistance) {
                    closestDistance = distance;
                    closest = zombie;
                }
            }

            return closest;
        }

        private Chicken findNearbyChicken(ServerLevel level) {
            AABB searchBox = villager.getBoundingBox()
                    .inflate(TARGET_SEARCH_RADIUS);

            Chicken closest = null;
            double closestDistance = TARGET_SEARCH_RADIUS_SQUARED;

            for (Chicken chicken : level.getEntitiesOfClass(
                    Chicken.class,
                    searchBox
            )) {
                if (!chicken.isAlive()
                        || !villager.hasLineOfSight(chicken)) {
                    continue;
                }

                double distance = villager.distanceToSqr(chicken);

                if (distance < closestDistance) {
                    closestDistance = distance;
                    closest = chicken;
                }
            }

            return closest;
        }
        private boolean hasProjectiles() {
            var inventory = villager.getInventory();

            for (int slot = 0; slot < inventory.getContainerSize(); slot++) {
                ItemStack stack = inventory.getItem(slot);

                if (stack.is(Items.EGG) || stack.is(Items.SNOWBALL)) {
                    return true;
                }
            }

            return false;
        }

        private void throwProjectile(ServerLevel level) {
            var inventory = villager.getInventory();

            Zombie zombieTarget = findNearbyZombie(level);

            LivingEntity target = zombieTarget;
            boolean chickenThrow = false;

            if (target == null) {
                if (level.getGameTime() < nextChickenThrowTick
                        || findSlot(Items.EGG) < 0) {
                    return;
                }

                Chicken chickenTarget = findNearbyChicken(level);

                if (chickenTarget == null) {
                    return;
                }

                target = chickenTarget;
                chickenThrow = true;
            }

            Item firstChoice = chickenThrow
                    ? Items.EGG
                    : (villager.getRandom().nextBoolean() ? Items.EGG : Items.SNOWBALL);

            Item secondChoice = firstChoice == Items.EGG
                    ? Items.SNOWBALL
                    : Items.EGG;

            int slot = findSlot(firstChoice);

            if (slot < 0 && !chickenThrow) {
                slot = findSlot(secondChoice);
            }

            if (slot < 0) {
                return;
            }

            ItemStack stack = inventory.getItem(slot);
            ItemStack thrown = stack.split(1);

            if (stack.isEmpty()) {
                inventory.setItem(slot, ItemStack.EMPTY);
            }

            ThrowableItemProjectile projectile;

            if (thrown.is(Items.EGG)) {
                projectile = new VillagerThrownEgg(level, villager, thrown);
            } else {
                projectile = new VillagerSnowball(level, villager, thrown);
            }

            Vec3 origin = villager.getEyePosition();

            projectile.setPos(
                    origin.x,
                    origin.y,
                    origin.z
            );

            Vec3 destination = target.position().add(
                    0.0,
                    target.getBbHeight() * 0.5,
                    0.0
            );

            Vec3 direction = destination.subtract(origin);

            double horizontalDistance = Math.sqrt(
                    direction.x * direction.x
                            + direction.z * direction.z
            );

            direction = new Vec3(
                    direction.x,
                    direction.y + horizontalDistance * TARGET_ARC_COMPENSATION,
                    direction.z
            );

            faceDirection(origin, direction);

            projectile.shoot(
                    direction.x,
                    direction.y,
                    direction.z,
                    THROW_SPEED,
                    TARGETED_THROW_INACCURACY
            );

            if (!level.addFreshEntity(projectile)) {
                if (stack.isEmpty()) {
                    inventory.setItem(slot, thrown);
                } else {
                    stack.grow(1);
                }

                return;
            }

            if (chickenThrow) {
                nextChickenThrowTick = level.getGameTime()
                        + CHICKEN_THROW_INTERVAL;
            }
        }
        private void faceDirection(Vec3 origin, Vec3 direction) {
            direction = direction.normalize();

            double horizontalDistance = Math.sqrt(
                    direction.x * direction.x
                            + direction.z * direction.z
            );

            float yaw = (float) (
                    Math.toDegrees(
                            Math.atan2(direction.z, direction.x)
                    ) - 90.0
            );

            float pitch = (float) -Math.toDegrees(
                    Math.atan2(direction.y, horizontalDistance)
            );

            villager.setYRot(yaw);
            villager.setYHeadRot(yaw);
            villager.setYBodyRot(yaw);
            villager.setXRot(pitch);

            Vec3 lookTarget = origin.add(direction.scale(10.0));

            villager.getLookControl().setLookAt(
                    lookTarget.x,
                    lookTarget.y,
                    lookTarget.z
            );
        }
        private int findSlot(Item item) {
            var inventory = villager.getInventory();

            for (int slot = 0; slot < inventory.getContainerSize(); slot++) {
                if (inventory.getItem(slot).is(item)) {
                    return slot;
                }
            }

            return -1;
        }
    }
    private static final class VillagerThrownEgg extends ThrownEgg {
        private VillagerThrownEgg(
                ServerLevel level,
                Villager owner,
                ItemStack stack
        ) {
            super(level, owner, stack);
        }

        @Override
        protected void onHitEntity(EntityHitResult hitResult) {
            super.onHitEntity(hitResult);
            applyZombieHitEffects(this, hitResult);
        }
    }

    private static final class VillagerSnowball extends Snowball {
        private VillagerSnowball(
                ServerLevel level,
                Villager owner,
                ItemStack stack
        ) {
            super(level, owner, stack);
        }

        @Override
        protected void onHitEntity(EntityHitResult hitResult) {
            super.onHitEntity(hitResult);
            applyZombieHitEffects(this, hitResult);
        }
    }
}