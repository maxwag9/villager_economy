package dev.villagereconomy.client;

import dev.villagereconomy.client.render.VillagerShearsRenderer;
import net.fabricmc.api.ClientModInitializer;

public class VillagerEconomyClient implements ClientModInitializer {
	@Override
	public void onInitializeClient() {
		// This entrypoint is suitable for setting up client-specific logic, such as rendering.
        VillagerShearsRenderer.initialize();
	}
}