package dev.minephone.client;

import com.mojang.blaze3d.platform.InputConstants;
import dev.minephone.client.network.MinePhoneService;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.Identifier;

public final class MinePhoneClient implements ClientModInitializer {
    private static final KeyMapping.Category CATEGORY = KeyMapping.Category.register(
            Identifier.fromNamespaceAndPath("minephone", "main")
    );
    private static KeyMapping openPhoneKey;
    private static MinePhoneService service;

    public static MinePhoneService service() {
        return service;
    }

    @Override
    public void onInitializeClient() {
        service = new MinePhoneService();
        openPhoneKey = KeyBindingHelper.registerKeyBinding(new KeyMapping(
                "key.minephone.open_phone",
                InputConstants.Type.KEYSYM,
                InputConstants.KEY_P,
                CATEGORY
        ));

        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            while (openPhoneKey.consumeClick()) {
                if (client.player == null) continue;
                if (client.screen instanceof PhoneScreen) {
                    client.setScreen(null);
                } else if (client.screen == null) {
                    service.refreshAll();
                    client.setScreen(new PhoneScreen());
                }
            }
        });
    }
}
