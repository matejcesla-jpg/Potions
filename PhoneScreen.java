package dev.minephone.client;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

public final class PhoneScreen extends Screen {
    private static final int PHONE_WIDTH = 276;
    private static final int PHONE_HEIGHT = 430;

    private String currentPage = "Home";

    public PhoneScreen() {
        super(Component.literal("MinePhone"));
    }

    @Override
    protected void init() {
        int left = (this.width - PHONE_WIDTH) / 2;
        int top = (this.height - PHONE_HEIGHT) / 2;

        addAppButton("Messages", left + 24, top + 115, () -> currentPage = "Messages");
        addAppButton("Contacts", left + 144, top + 115, () -> currentPage = "Contacts");
        addAppButton("FaceTime", left + 24, top + 195, () -> currentPage = "FaceTime");
        addAppButton("Gallery", left + 144, top + 195, () -> currentPage = "Gallery");
        addAppButton("Settings", left + 24, top + 275, () -> currentPage = "Settings");
        addAppButton("Profile", left + 144, top + 275, () -> currentPage = "Profile");

        addRenderableWidget(Button.builder(Component.literal("← Home"), button -> currentPage = "Home")
                .bounds(left + 18, top + PHONE_HEIGHT - 48, 105, 24)
                .build());
        addRenderableWidget(Button.builder(Component.literal("Close"), button -> onClose())
                .bounds(left + PHONE_WIDTH - 123, top + PHONE_HEIGHT - 48, 105, 24)
                .build());
    }

    private void addAppButton(String label, int x, int y, Runnable action) {
        addRenderableWidget(Button.builder(Component.literal(label), button -> action.run())
                .bounds(x, y, 108, 48)
                .build());
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        graphics.fill(0, 0, this.width, this.height, 0x99000000);

        int left = (this.width - PHONE_WIDTH) / 2;
        int top = (this.height - PHONE_HEIGHT) / 2;

        // Outer phone frame and screen.
        graphics.fill(left, top, left + PHONE_WIDTH, top + PHONE_HEIGHT, 0xFF090909);
        graphics.fill(left + 7, top + 7, left + PHONE_WIDTH - 7, top + PHONE_HEIGHT - 7, 0xFF171923);

        // Dynamic Island.
        graphics.fill(left + 94, top + 13, left + 182, top + 31, 0xFF050505);

        graphics.drawString(this.font, "9:41", left + 20, top + 17, 0xFFFFFFFF, false);
        graphics.drawString(this.font, "MinePhone", left + 18, top + 48, 0xFFFFFFFF, false);
        graphics.drawString(this.font, "Wi-Fi  •  100%", left + PHONE_WIDTH - 93, top + 18, 0xFFDDDDDD, false);

        if ("Home".equals(currentPage)) {
            graphics.drawCenteredString(this.font, "Welcome to MinePhone", this.width / 2, top + 78, 0xFFFFFFFF);
            graphics.drawCenteredString(this.font, "Choose an app", this.width / 2, top + 96, 0xFFB8BBC8);
        } else {
            graphics.drawCenteredString(this.font, currentPage, this.width / 2, top + 82, 0xFFFFFFFF);
            String message = switch (currentPage) {
                case "Messages" -> "Your conversations will appear here.";
                case "Contacts" -> "Find friends by Minecraft username.";
                case "FaceTime" -> "Voice and video calls are coming later.";
                case "Gallery" -> "Your screenshots and saved images.";
                case "Settings" -> "Wallpaper and phone preferences.";
                case "Profile" -> "Your MinePhone account.";
                default -> "";
            };
            graphics.drawCenteredString(this.font, message, this.width / 2, top + 105, 0xFFB8BBC8);
        }

        super.render(graphics, mouseX, mouseY, partialTick);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
