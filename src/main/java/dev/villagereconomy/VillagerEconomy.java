package dev.villagereconomy;
import dev.villagereconomy.storage.VillagerStorageManagement;
import dev.villagereconomy.storage.VillagerStorageProfession;
import dev.villagereconomy.trading.*;
import net.fabricmc.api.ModInitializer;

import net.minecraft.resources.Identifier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class VillagerEconomy implements ModInitializer {
	public static final String MOD_ID = "villager_economy";

	// This logger is used to write text to the console and the log file.
	// It is considered best practice to use your mod id as the logger's name.
	// That way, it's clear which mod wrote info, warnings, and errors.
	public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

	@Override
	public void onInitialize() {
		// This code runs as soon as Minecraft is in a mod-load-ready state.
		// However, some things (like resources) may still be uninitialized.
		// Proceed with mild caution.

		LOGGER.info("Loading 'Villager Economy' mod by maxwag9!");
        VillagerInventory.initialize();
        VillagerHunger.initialize();
        VillagerTrading.initialize();
        VillagerJunkDisposal.initialize();
        VillagerPickupProtection.initialize();
        VillagerProjectileThrowing.initialize();
        VillagerShepherding.initialize();
        VillagerLivestockManagement.initialize();
        VillagerStorageProfession.register();
        VillagerStorageManagement.initialize();
	}

	public static Identifier id(String path) {
		return Identifier.fromNamespaceAndPath(MOD_ID, path);
	}
}
