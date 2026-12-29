package dev.villagereconomy.trading;

import com.mojang.serialization.Codec;
import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry;
import net.fabricmc.fabric.api.attachment.v1.AttachmentType;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.minecraft.core.Holder;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.entity.animal.chicken.Chicken;
import net.minecraft.world.entity.animal.cow.Cow;
import net.minecraft.world.entity.animal.pig.Pig;
import net.minecraft.world.entity.animal.sheep.Sheep;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.entity.npc.villager.VillagerProfession;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.phys.AABB;

import java.util.*;

public final class VillagerLivestockManagement {
    private static final AttachmentType<String> HERD_OWNER =
            AttachmentRegistry.createPersistent(
                    Identifier.fromNamespaceAndPath(
                            "villager_economy",
                            "livestock_owner"
                    ),
                    Codec.STRING
            );
    private static final AttachmentType<String> HERD_OWNER_NAME =
            AttachmentRegistry.createPersistent(
                    Identifier.fromNamespaceAndPath(
                            "villager_economy",
                            "livestock_owner_name"
                    ),
                    Codec.STRING
            );
    private static final List<LivestockRule> RULES = List.of(
            new LivestockRule(
                    VillagerProfession.SHEPHERD,
                    Sheep.class,
                    20,
                    true
            ),
            new LivestockRule(
                    VillagerProfession.BUTCHER,
                    Pig.class,
                    20,
                    false
            ),
            new LivestockRule(
                    VillagerProfession.BUTCHER,
                    Chicken.class,
                    30,
                    false
            ),
            new LivestockRule(
                    VillagerProfession.LEATHERWORKER,
                    Cow.class,
                    15,
                    false
            )
    );

    private static final int GOAL_PRIORITY = 12;

    private static final long SEARCH_INTERVAL = 100L;
    private static final long ACTION_COOLDOWN = 100L;
    private static final long MAX_TRAVEL_TIME = 400L;

    private static final double HERD_RANGE = 32.0;
    private static final double HERD_VERTICAL_RANGE = 12.0;

    private static final double ARRIVAL_RANGE_SQUARED = 9.0;
    private static final double MAX_BREEDING_PAIR_DISTANCE_SQUARED = 64.0;

    private static final double WALK_SPEED = 0.5;

    private VillagerLivestockManagement() {
    }

    public static void initialize() {
        ServerEntityEvents.ENTITY_LOAD.register((entity, level) -> {
            if (entity instanceof Villager villager) {
                villager.goalSelector.addGoal(
                        GOAL_PRIORITY,
                        new LivestockGoal(villager)
                );

                releaseInvalidHerds(villager);
            }
        });

        ServerLivingEntityEvents.AFTER_DEATH.register(
                (entity, damageSource) -> {
                    if (entity instanceof Villager villager) {
                        releaseHerd(villager);
                    }
                }
        );
    }

    public static boolean isManagedBy(
            Villager villager,
            Animal animal
    ) {
        LivestockRule rule = findRule(villager, animal);

        if (rule == null) {
            return false;
        }

        String owner = animal.getAttached(HERD_OWNER);
        String villagerId = villager.getUUID().toString();

        if (owner != null) {
            return owner.equals(villagerId);
        }

        Villager nearestManager = findNearestManager(animal);

        if (nearestManager == null) {
            return false;
        }

        animal.setAttached(
                HERD_OWNER,
                nearestManager.getUUID().toString()
        );
        animal.setAttached(
                HERD_OWNER_NAME,
                nearestManager.getName().getString()
        );
        return nearestManager == villager;
    }

    private static Villager findNearestManager(Animal animal) {
        AABB searchBox = animal.getBoundingBox().inflate(
                HERD_RANGE,
                HERD_VERTICAL_RANGE,
                HERD_RANGE
        );

        List<Villager> candidates = animal.level().getEntitiesOfClass(
                Villager.class,
                searchBox,
                villager -> villager.isAlive()
                        && !villager.isBaby()
                        && findRule(villager, animal) != null
        );

        Villager closest = null;
        double closestDistance = Double.MAX_VALUE;

        for (Villager candidate : candidates) {
            double distance = candidate.distanceToSqr(animal);

            if (distance < closestDistance
                    || (distance == closestDistance
                    && closest != null
                    && candidate.getUUID().compareTo(closest.getUUID()) < 0)) {
                closest = candidate;
                closestDistance = distance;
            }
        }

        return closest;
    }

    private static LivestockRule findRule(
            Villager villager,
            Animal animal
    ) {
        for (LivestockRule rule : RULES) {
            if (villager.getVillagerData().profession().is(rule.profession())
                    && rule.animalClass().isInstance(animal)) {
                return rule;
            }
        }

        return null;
    }

    private static void releaseHerd(Villager villager) {
        clearHerd(villager, false);
    }

    private static void releaseInvalidHerds(Villager villager) {
        clearHerd(villager, true);
    }

    private static void clearHerd(
            Villager villager,
            boolean invalidOnly
    ) {
        if (!(villager.level() instanceof ServerLevel level)) {
            return;
        }

        String ownerId = villager.getUUID().toString();

        for (var entity : level.getAllEntities()) {
            if (!(entity instanceof Animal animal)
                    || !ownerId.equals(animal.getAttached(HERD_OWNER))) {
                continue;
            }

            if (invalidOnly && findRule(villager, animal) != null) {
                continue;
            }

            animal.removeAttached(HERD_OWNER);
            animal.removeAttached(HERD_OWNER_NAME);
        }
    }
    public static boolean hasHerdProfile(Villager villager) {
        return RULES.stream().anyMatch(
                rule -> villager.getVillagerData()
                        .profession()
                        .is(rule.profession())
        );
    }

    public static int getHerdColor(Villager villager) {
        return createHerdColor(villager.getUUID());
    }

    public static int getHerdColor(Animal animal) {
        String ownerId = animal.getAttached(HERD_OWNER);

        if (ownerId == null) {
            return -1;
        }

        try {
            return createHerdColor(UUID.fromString(ownerId));
        } catch (IllegalArgumentException ignored) {
            return -1;
        }
    }

    private static int createHerdColor(UUID uuid) {
        long hash = uuid.getMostSignificantBits()
                ^ Long.rotateLeft(uuid.getLeastSignificantBits(), 23);

        float hue = Math.floorMod(hash, 3600L) / 3600.0F;
        float saturation = 0.72F;
        float brightness = 0.95F;

        float chroma = brightness * saturation;
        float intermediate = chroma * (
                1.0F - Math.abs((hue * 6.0F) % 2.0F - 1.0F)
        );
        float offset = brightness - chroma;

        float red;
        float green;
        float blue;

        switch ((int) (hue * 6.0F)) {
            case 0 -> {
                red = chroma;
                green = intermediate;
                blue = 0.0F;
            }
            case 1 -> {
                red = intermediate;
                green = chroma;
                blue = 0.0F;
            }
            case 2 -> {
                red = 0.0F;
                green = chroma;
                blue = intermediate;
            }
            case 3 -> {
                red = 0.0F;
                green = intermediate;
                blue = chroma;
            }
            case 4 -> {
                red = intermediate;
                green = 0.0F;
                blue = chroma;
            }
            default -> {
                red = chroma;
                green = 0.0F;
                blue = intermediate;
            }
        }

        int r = Math.round((red + offset) * 255.0F);
        int g = Math.round((green + offset) * 255.0F);
        int b = Math.round((blue + offset) * 255.0F);

        return (r << 16) | (g << 8) | b;
    }

    private static String formatHerdIdentifier(String uuid) {
        String compact = uuid.replace("-", "");

        if (compact.length() > 12) {
            compact = compact.substring(0, 12);
        }

        return "Herd #" + compact.toUpperCase(Locale.ROOT);
    }

    public static HerdCounts getHerdCounts(Villager villager) {
        if (!(villager.level() instanceof ServerLevel level)) {
            return new HerdCounts(0, 0, 0, 0);
        }

        String ownerId = villager.getUUID().toString();

        AABB searchBox = villager.getBoundingBox().inflate(
                HERD_RANGE,
                HERD_VERTICAL_RANGE,
                HERD_RANGE
        );

        int sheep = 0;
        int pigs = 0;
        int chickens = 0;
        int cows = 0;

        for (Animal animal : level.getEntitiesOfClass(
                Animal.class,
                searchBox,
                candidate -> ownerId.equals(
                        candidate.getAttached(HERD_OWNER)
                )
        )) {
            if (animal instanceof Sheep) {
                sheep++;
            } else if (animal instanceof Pig) {
                pigs++;
            } else if (animal instanceof Chicken) {
                chickens++;
            } else if (animal instanceof Cow) {
                cows++;
            }
        }

        return new HerdCounts(sheep, pigs, chickens, cows);
    }

    public record HerdCounts(
            int sheep,
            int pigs,
            int chickens,
            int cows
    ) {
    }
    private record LivestockRule(
            ResourceKey<VillagerProfession> profession,
            Class<? extends Animal> animalClass,
            int maximumPopulation,
            boolean shearBeforeSlaughter
    ) {
    }

    private record HerdSnapshot(
            LivestockRule rule,
            List<Animal> animals
    ) {
    }

    private record BreedingPair(
            Animal first,
            Animal second
    ) {
    }

    private record FoodSlots(
            int first,
            int second
    ) {
    }

    private enum Action {
        BREED,
        SLAUGHTER
    }

    private static final class LivestockGoal extends Goal {
        private final Villager villager;

        private LivestockRule activeRule;
        private Action action;

        private Animal target;
        private Animal partner;
        private Path path;

        private long nextSearchTick;
        private long startedAt;
        private boolean holdingBreedingItem;
        private boolean finished;
        private Holder<VillagerProfession> lastProfession;
        private LivestockGoal(Villager villager) {
            this.villager = villager;
            this.lastProfession = villager.getVillagerData().profession();

            this.setFlags(EnumSet.of(
                    Goal.Flag.MOVE,
                    Goal.Flag.LOOK
            ));
        }

        @Override
        public boolean canUse() {
            synchronizeProfession();

            if (!villager.isAlive()
                    || villager.isBaby()
                    || !VillagerHunger.isWorkTime(villager)) {
                return false;
            }

            long gameTime = getLevel().getGameTime();

            if (gameTime < nextSearchTick) {
                return false;
            }

            nextSearchTick = gameTime + SEARCH_INTERVAL;

            return findAction();
        }

        @Override
        public void start() {
            finished = false;
            startedAt = getLevel().getGameTime();

            if (action == Action.BREED && !holdBreedingItemFor(target)) {
                finish(false);
                return;
            }

            if (path != null
                    && !villager.getNavigation().moveTo(path, WALK_SPEED)) {
                returnHeldBreedingItem();
                finish(false);
            }
        }

        @Override
        public boolean canContinueToUse() {
            synchronizeProfession();

            if (activeRule == null
                    || !villager.getVillagerData().profession()
                    .is(activeRule.profession())
                    || !VillagerHunger.isWorkTime(villager)
                    || finished
                    || target == null
                    || !target.isAlive()) {
                return false;
            }

            if (action == Action.BREED) {
                if (!target.canFallInLove()) {
                    return false;
                }

                if (partner != null
                        && (!partner.isAlive() || !partner.canFallInLove())) {
                    return false;
                }
            }

            if (action == Action.BREED
                    && partner != null
                    && (!partner.isAlive() || partner.isBaby())) {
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
            if (!VillagerHunger.isWorkTime(villager)) {
                villager.getNavigation().stop();
                finish(false);
                return;
            }

            if (target == null || !target.isAlive()) {
                finish(false);
                return;
            }

            villager.getLookControl().setLookAt(
                    target,
                    30.0F,
                    30.0F
            );

            if (hasArrived()) {
                villager.getNavigation().stop();

                if (action == Action.BREED) {
                    if (!feedCurrentAnimal()) {
                        finish(false);
                        return;
                    }

                    if (partner != null) {
                        Animal nextTarget = partner;
                        partner = null;
                        target = nextTarget;

                        if (!holdBreedingItemFor(target)
                                || !navigateToTarget()) {
                            finish(false);
                        }

                        return;
                    }

                    finish(true);
                    return;
                }

                finish(slaughter());
                return;
            }

            if (villager.getNavigation().isDone()
                    || getLevel().getGameTime() - startedAt >= MAX_TRAVEL_TIME) {
                finish(false);
            }
        }
        private void synchronizeProfession() {
            Holder<VillagerProfession> profession =
                    villager.getVillagerData().profession();

            if (profession.equals(lastProfession)) {
                return;
            }

            releaseInvalidHerds(villager);
            lastProfession = profession;
        }
        @Override
        public void stop() {
            villager.getNavigation().stop();

            returnHeldBreedingItem();

            target = null;
            partner = null;
            path = null;
            activeRule = null;
            action = null;
            finished = true;

            nextSearchTick = Math.max(
                    nextSearchTick,
                    getLevel().getGameTime() + SEARCH_INTERVAL
            );
        }

        @Override
        public boolean requiresUpdateEveryTick() {
            return true;
        }

        private boolean findAction() {
            List<HerdSnapshot> herds = new ArrayList<>();

            for (LivestockRule rule : RULES) {
                if (!villager.getVillagerData().profession().is(rule.profession())) {
                    continue;
                }

                List<Animal> animals = findHerd(rule);

                herds.add(new HerdSnapshot(rule, animals));
            }

            for (HerdSnapshot herd : herds) {
                LivestockRule rule = herd.rule();

                if (herd.animals().size() <= rule.maximumPopulation()) {
                    continue;
                }

                Animal candidate = findCullCandidate(
                        herd.animals(),
                        rule
                );

                if (candidate != null
                        && prepareAction(
                        rule,
                        Action.SLAUGHTER,
                        candidate,
                        null
                )) {
                    return true;
                }
            }

            for (HerdSnapshot herd : herds) {
                LivestockRule rule = herd.rule();

                if (herd.animals().size() >= rule.maximumPopulation()) {
                    continue;
                }

                BreedingPair pair = findBreedingPair(herd.animals());

                if (pair == null
                        || findFoodSlots(pair.first()) == null) {
                    continue;
                }

                if (prepareAction(
                        rule,
                        Action.BREED,
                        pair.first(),
                        pair.second()
                )) {
                    return true;
                }
            }

            return false;
        }

        private List<Animal> findHerd(LivestockRule rule) {
            AABB searchBox = villager.getBoundingBox().inflate(
                    HERD_RANGE,
                    HERD_VERTICAL_RANGE,
                    HERD_RANGE
            );

            return getLevel().getEntitiesOfClass(
                    Animal.class,
                    searchBox,
                    animal -> rule.animalClass().isInstance(animal)
                            && isManagedBy(villager, animal)
            );
        }

        private Animal findCullCandidate(
                List<Animal> animals,
                LivestockRule rule
        ) {
            Animal closest = null;
            double closestDistance = Double.MAX_VALUE;

            for (Animal animal : animals) {
                if (!canCull(animal, rule)) {
                    continue;
                }

                double distance = villager.distanceToSqr(animal);

                if (distance < closestDistance) {
                    closest = animal;
                    closestDistance = distance;
                }
            }

            return closest;
        }

        private boolean canCull(
                Animal animal,
                LivestockRule rule
        ) {
            if (!animal.isAlive()
                    || animal.isBaby()
                    || animal.hasCustomName()) {
                return false;
            }

            if (rule.shearBeforeSlaughter()
                    && animal instanceof Sheep sheep
                    && !sheep.isSheared()) {
                return false;
            }

            return true;
        }

        private BreedingPair findBreedingPair(List<Animal> animals) {
            for (int firstIndex = 0;
                 firstIndex < animals.size();
                 firstIndex++) {

                Animal first = animals.get(firstIndex);

                if (!first.canFallInLove()) {
                    continue;
                }

                for (int secondIndex = firstIndex + 1;
                     secondIndex < animals.size();
                     secondIndex++) {

                    Animal second = animals.get(secondIndex);

                    if (!second.canFallInLove()
                            || first.getClass() != second.getClass()
                            || first.distanceToSqr(second)
                            > MAX_BREEDING_PAIR_DISTANCE_SQUARED) {
                        continue;
                    }

                    if (findFoodSlots(first) != null) {
                        return new BreedingPair(first, second);
                    }
                }
            }

            return null;
        }

        private FoodSlots findFoodSlots(Animal animal) {
            var inventory = villager.getInventory();

            for (int firstSlot = 0;
                 firstSlot < inventory.getContainerSize();
                 firstSlot++) {

                ItemStack firstStack = inventory.getItem(firstSlot);

                if (firstStack.isEmpty() || !animal.isFood(firstStack)) {
                    continue;
                }

                if (firstStack.getCount() >= 2) {
                    return new FoodSlots(firstSlot, firstSlot);
                }

                for (int secondSlot = firstSlot + 1;
                     secondSlot < inventory.getContainerSize();
                     secondSlot++) {

                    ItemStack secondStack = inventory.getItem(secondSlot);

                    if (!secondStack.isEmpty() && animal.isFood(secondStack)) {
                        return new FoodSlots(firstSlot, secondSlot);
                    }
                }
            }

            return null;
        }

        private boolean prepareAction(
                LivestockRule rule,
                Action action,
                Animal target,
                Animal partner
        ) {
            Path candidatePath = null;

            if (villager.distanceToSqr(target) > ARRIVAL_RANGE_SQUARED) {
                candidatePath = villager.getNavigation().createPath(
                        target,
                        0
                );

                if (candidatePath == null || !candidatePath.canReach()) {
                    return false;
                }
            }

            this.activeRule = rule;
            this.action = action;
            this.target = target;
            this.partner = partner;
            this.path = candidatePath;

            return true;
        }

        private boolean hasArrived() {
            return target != null
                    && villager.distanceToSqr(target)
                    <= ARRIVAL_RANGE_SQUARED;
        }

        private boolean holdBreedingItemFor(Animal animal) {
            if (animal == null
                    || !animal.isAlive()
                    || !animal.canFallInLove()
                    || !makeMainHandAvailable()) {
                return false;
            }

            var inventory = villager.getInventory();

            for (int slot = 0; slot < inventory.getContainerSize(); slot++) {
                ItemStack source = inventory.getItem(slot);

                if (source.isEmpty() || !animal.isFood(source)) {
                    continue;
                }

                ItemStack held = source.split(1);

                if (source.isEmpty()) {
                    inventory.setItem(slot, ItemStack.EMPTY);
                }

                villager.setItemSlot(
                        EquipmentSlot.MAINHAND,
                        held
                );

                holdingBreedingItem = true;
                return true;
            }

            return false;
        }

        private boolean feedCurrentAnimal() {
            if (!holdingBreedingItem
                    || target == null
                    || !target.isAlive()
                    || !target.canFallInLove()) {
                return false;
            }

            ItemStack held = villager.getMainHandItem();

            if (held.isEmpty() || !target.isFood(held)) {
                return false;
            }

            target.setInLove(null);

            if (!target.isInLove()) {
                return false;
            }

            villager.setItemSlot(
                    EquipmentSlot.MAINHAND,
                    ItemStack.EMPTY
            );

            holdingBreedingItem = false;
            return true;
        }

        private boolean navigateToTarget() {
            Path candidatePath = null;

            if (villager.distanceToSqr(target) > ARRIVAL_RANGE_SQUARED) {
                candidatePath = villager.getNavigation().createPath(
                        target,
                        0
                );

                if (candidatePath == null || !candidatePath.canReach()) {
                    return false;
                }
            }

            path = candidatePath;
            startedAt = getLevel().getGameTime();

            return path == null
                    || villager.getNavigation().moveTo(path, WALK_SPEED);
        }

        private boolean makeMainHandAvailable() {
            if (VillagerHunger.isDrinking(villager)) {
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

        private void returnHeldBreedingItem() {
            if (!holdingBreedingItem) {
                return;
            }

            ItemStack held = villager.getMainHandItem().copy();

            villager.setItemSlot(
                    EquipmentSlot.MAINHAND,
                    ItemStack.EMPTY
            );

            holdingBreedingItem = false;

            if (held.isEmpty()) {
                return;
            }

            ItemStack remaining = villager.getInventory().addItem(held);

            if (!remaining.isEmpty()) {
                villager.spawnAtLocation(getLevel(), remaining);
            }
        }

        private int countHerd(LivestockRule rule) {
            return findHerd(rule).size();
        }

        private boolean slaughter() {
            if (activeRule == null
                    || target == null
                    || !target.isAlive()
                    || !isManagedBy(villager, target)
                    || !canCull(target, activeRule)
                    || countHerd(activeRule) <= activeRule.maximumPopulation()) {
                return false;
            }

            ServerLevel level = getLevel();

            AABB lootBox = target.getBoundingBox().inflate(3.0);

            Set<UUID> existingDrops = new HashSet<>();

            for (ItemEntity itemEntity : level.getEntitiesOfClass(
                    ItemEntity.class,
                    lootBox
            )) {
                existingDrops.add(itemEntity.getUUID());
            }

            target.hurtServer(
                    level,
                    level.damageSources().mobAttack(villager),
                    target.getHealth() + 1.0F
            );

            if (!target.isDeadOrDying()) {
                return false;
            }

            collectLoot(level, lootBox, existingDrops);

            return true;
        }

        private void collectLoot(
                ServerLevel level,
                AABB lootBox,
                Set<UUID> existingDrops
        ) {
            var inventory = villager.getInventory();

            for (ItemEntity itemEntity : level.getEntitiesOfClass(
                    ItemEntity.class,
                    lootBox
            )) {
                if (existingDrops.contains(itemEntity.getUUID())) {
                    continue;
                }

                ItemStack remaining = inventory.addItem(
                        itemEntity.getItem().copy()
                );

                if (remaining.isEmpty()) {
                    itemEntity.discard();
                } else {
                    itemEntity.setItem(remaining);
                }
            }
        }

        private void finish(boolean success) {
            finished = true;

            nextSearchTick = getLevel().getGameTime()
                    + (success ? ACTION_COOLDOWN : SEARCH_INTERVAL);
        }

        private ServerLevel getLevel() {
            return (ServerLevel) villager.level();
        }
    }
}