package social.imnotvery.snerlock.client;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.fabricmc.fabric.api.client.message.v1.ClientSendMessageEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.minecraft.client.KeyMapping;
import net.minecraft.resources.Identifier;
import social.imnotvery.snerlock.client.coreprotect.CoreProtectVisualizer;
import social.imnotvery.snerlock.client.coreprotect.CoreProtectHistory;
import social.imnotvery.snerlock.client.coreprotect.CoreProtectHistoryScreen;

public class SnerlockClient implements ClientModInitializer {

	private static final KeyMapping.Category KEY_CATEGORY = KeyMapping.Category.register(
			Identifier.fromNamespaceAndPath("snerlock", "general")
	);
	private static final CoreProtectVisualizer CORE_PROTECT_VISUALIZER = new CoreProtectVisualizer();
	private static final CoreProtectHistory CORE_PROTECT_HISTORY = new CoreProtectHistory(
			FabricLoader.getInstance().getGameDir().resolve("snerlock").resolve("config.json")
	);
	private static final KeyMapping HISTORY_KEY = KeyMappingHelper.registerKeyMapping(new KeyMapping(
			"key.snerlock.coreprotect_history", InputConstants.Type.KEYBOARD, InputConstants.KEY_F6, KEY_CATEGORY
	));

	private static final KeyMapping TOGGLE_RECORDING_KEY = KeyMappingHelper.registerKeyMapping(new KeyMapping(
			"key.snerlock.toggle_coreprotect_capture",
			InputConstants.Type.KEYBOARD,
			InputConstants.KEY_F8,
			KEY_CATEGORY
	));

	private static final KeyMapping CLEAR_RECORDING_KEY = KeyMappingHelper.registerKeyMapping(new KeyMapping(
			"key.snerlock.clear_coreprotect_capture",
			InputConstants.Type.KEYBOARD,
			InputConstants.KEY_F7,
			KEY_CATEGORY
	));

	@Override
	public void onInitializeClient() {

		ClientReceiveMessageEvents.CHAT.register((message, signedMessage, sender, params, receptionTimestamp) -> {
			CORE_PROTECT_VISUALIZER.handleMessage(message);
			CORE_PROTECT_HISTORY.handleMessage(message);
		});

		ClientReceiveMessageEvents.GAME.register(CORE_PROTECT_VISUALIZER::handleGameMessage);
		ClientReceiveMessageEvents.GAME.register((message, overlay) -> {
			if (!overlay) CORE_PROTECT_HISTORY.handleMessage(message);
		});
		ClientSendMessageEvents.COMMAND.register(CORE_PROTECT_HISTORY::handleCommand);
		ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> CORE_PROTECT_HISTORY.clear());

		ClientTickEvents.END_CLIENT_TICK.register(client -> {
			CORE_PROTECT_HISTORY.tick(client);
			while (HISTORY_KEY.consumeClick()) {
				client.setScreenAndShow(new CoreProtectHistoryScreen(CORE_PROTECT_HISTORY));
			}
			while (TOGGLE_RECORDING_KEY.consumeClick()) {
				CORE_PROTECT_VISUALIZER.toggleRecording(client);
			}

			while (CLEAR_RECORDING_KEY.consumeClick()) {
				CORE_PROTECT_VISUALIZER.clear(client);
			}
		});
	}

	public static CoreProtectVisualizer getCoreProtectVisualizer() {
		return CORE_PROTECT_VISUALIZER;
	}

	public static CoreProtectHistory getCoreProtectHistory() {
		return CORE_PROTECT_HISTORY;
	}
}
