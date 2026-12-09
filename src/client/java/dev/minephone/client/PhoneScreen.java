package dev.minephone.client;

import com.google.gson.JsonObject;
import dev.minephone.client.network.MinePhoneService;
import net.minecraft.client.Minecraft;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.util.FormattedCharSequence;

import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

/**
 * iOS-inspired MinePhone interface.
 * Uses Minecraft widgets for input/focus, but draws custom glass panels,
 * app icons, dock, status bar and controls on top of the vanilla widgets.
 */
public final class PhoneScreen extends Screen {
    private static final int PHONE_WIDTH = 390;
    private static final int PHONE_HEIGHT = 740;
    private static final DateTimeFormatter CLOCK = DateTimeFormatter.ofPattern("H:mm");
    private static final String[] WALLPAPER_NAMES = {"Midnight", "Ocean", "Sunset", "Forest"};
    private static final int[][] WALLPAPER_COLORS = {
            {0xFF17152F, 0xFF51416F, 0xFF111827},
            {0xFF063B58, 0xFF168AAD, 0xFF101D3A},
            {0xFF7C2D45, 0xFFE78355, 0xFF34204D},
            {0xFF123D35, 0xFF4F8B62, 0xFF142A36}
    };

    private enum VisualType { APP, DOCK, PILL, PRIMARY, ROW, WALLPAPER, BANNER, GLASS }
    private record VisualButton(int x, int y, int width, int height, String label,
                                String glyph, int color, VisualType type, int data) {}

    private final List<VisualButton> visualButtons = new ArrayList<>();
    private final MinePhoneService service;
    private String page = "Home";
    private String selectedFriendId = "";
    private String selectedFriendName = "";
    private boolean showingSearchResults = false;
    private EditBox usernameInput;
    private EditBox passwordInput;
    private EditBox searchInput;
    private EditBox messageInput;
    private EditBox backendInput;
    private int wallpaper = 0;
    private boolean notifications = true;

    public PhoneScreen() {
        super(Component.literal("MinePhone"));
        this.service = MinePhoneClient.service();
        if (service != null) {
            wallpaper = service.getWallpaper();
            notifications = service.areNotificationsEnabled();
        }
    }

    // ----------------------------- Layout / scaling -----------------------------

    private float uiScale() {
        float sx = (width - 24.0F) / PHONE_WIDTH;
        float sy = (height - 24.0F) / PHONE_HEIGHT;
        return Math.max(0.35F, Math.min(1.0F, Math.min(sx, sy)));
    }

    private float uiLeft(float scale) { return (width - PHONE_WIDTH * scale) / 2.0F; }
    private float uiTop(float scale) { return (height - PHONE_HEIGHT * scale) / 2.0F; }
    private double localX(double x, float scale) { return (x - uiLeft(scale)) / scale; }
    private double localY(double y, float scale) { return (y - uiTop(scale)) / scale; }

    @Override
    protected void init() {
        clearWidgets();
        visualButtons.clear();
        usernameInput = null;
        passwordInput = null;
        searchInput = null;
        messageInput = null;
        backendInput = null;

        switch (page) {
            case "Home" -> initHome();
            case "Account" -> initAccount();
            case "Contacts" -> initContacts();
            case "Chat" -> initChat();
            case "Settings" -> initSettings();
            case "Profile" -> initProfile();
            case "FaceTime" -> initFaceTime();
            case "Clock", "Camera", "Library", "Phone" -> initSimplePage();
            default -> page = "Home";
        }
    }

    private void initHome() {
        // First row: Phone, Contacts, FaceTime, Clock.
        addAppIcon("Phone", "☎", 0xFF26B96B, 24, 165, () -> openApp("Phone"));
        addAppIcon("Contacts", "●", 0xFF4C8FEA, 112, 165, () -> openApp("Contacts"));
        addAppIcon("FaceTime", "▣", 0xFF31B86A, 200, 165, () -> openApp("FaceTime"));
        addAppIcon("Clock", "◷", 0xFF202638, 288, 165, () -> openApp("Clock"));

        // Second row: Camera and Library, spaced like a compact iOS home screen.
        addAppIcon("Camera", "◉", 0xFF667184, 68, 286, () -> openApp("Camera"));
        addAppIcon("Library", "▤", 0xFF9270C8, 244, 286, () -> openApp("Library"));

        addButton("Search", "⌕", 24, 555, 342, 42, VisualType.GLASS, 0x66FFFFFF,
                b -> openApp("Contacts"));

        // Dock shortcuts: Phone, Messages, Contacts, Settings.
        addDockIcon("Phone", "☎", 0xFF28B86B, 35, 625, () -> openApp("Phone"));
        addDockIcon("Messages", "✉", 0xFF3389C9, 119, 625, () -> openApp("Messages"));
        addDockIcon("Contacts", "●", 0xFF478DE8, 203, 625, () -> openApp("Contacts"));
        addDockIcon("Settings", "⚙", 0xFF727B8E, 287, 625, () -> openApp("Settings"));

        // Tapping the notification banner opens account setup when signed out.
        addButton("Notification", "", 18, 72, 354, 72, VisualType.BANNER, 0x40FFFFFF,
                b -> { if (service == null || !service.isAuthenticated()) navigate("Account"); });
    }

    private void initAccount() {
        addBackButton();
        usernameInput = createInput(34, 260, 322, 40, "MinePhone username", 16);
        passwordInput = createInput(34, 314, 322, 40, "Password (10+ characters)", 128);
        passwordInput.addFormatter((value, firstCharacterIndex) -> {
            String masked = "•".repeat(value.length());
            int start = Math.min(firstCharacterIndex, masked.length());
            return FormattedCharSequence.forward(masked.substring(start), Style.EMPTY);
        });
        addButton("Sign in", "", 34, 382, 154, 42, VisualType.PRIMARY, 0xFF2878F0, b -> authenticate(false));
        addButton("Create account", "", 202, 382, 154, 42, VisualType.PILL, 0xEFFFFFFF, b -> authenticate(true));
    }

    private void initContacts() {
        addBackButton();
        searchInput = createInput(24, 130, 244, 38, "Find username", 16);
        addButton("Search", "⌕", 278, 130, 88, 38, VisualType.PRIMARY, 0xFF2878F0, b -> {
            showingSearchResults = true;
            if (service != null) service.searchUsers(searchInput.getValue())
                    .whenComplete((ignored, error) -> runOnUi(() -> init(Minecraft.getInstance(), width, height)));
        });
        addButton("Refresh", "↻", 265, 87, 101, 28, VisualType.PILL, 0x55FFFFFF, b -> {
            showingSearchResults = false;
            if (service != null) service.refreshAll()
                    .whenComplete((ignored, error) -> runOnUi(() -> init(Minecraft.getInstance(), width, height)));
        });

        if (service == null || !service.isAuthenticated()) {
            addButton("Sign in to use contacts", "", 26, 280, 338, 48, VisualType.PRIMARY, 0xFF2878F0, b -> navigate("Account"));
            return;
        }

        if (showingSearchResults) {
            List<JsonObject> results = service.getSearchResults();
            int y = 204;
            for (JsonObject result : results.subList(0, Math.min(8, results.size()))) {
                String id = value(result, "id");
                String name = value(result, "username");
                boolean friend = result.has("friend") && result.get("friend").getAsBoolean();
                addButton(friend ? name : "+  Add " + name, "›", 24, y, 342, 40,
                        VisualType.ROW, friend ? 0x42FFFFFF : 0xFF2878F0, b -> {
                            if (friend) openChat(id, name);
                            else service.requestFriend(id).whenComplete((ignored, error) -> runOnUi(() -> init(Minecraft.getInstance(), width, height)));
                        });
                y += 46;
            }
        } else {
            int y = 204;
            for (JsonObject friend : service.getFriends().subList(0, Math.min(7, service.getFriends().size()))) {
                String id = value(friend, "id");
                String name = value(friend, "username");
                boolean online = friend.has("online") && friend.get("online").getAsBoolean();
                addButton(name, online ? "●" : "○", 24, y, 342, 40, VisualType.ROW,
                        online ? 0xFF1E9560 : 0x42FFFFFF, b -> openChat(id, name));
                y += 46;
            }
            int requestY = Math.max(y + 8, 530);
            for (JsonObject request : service.getFriendRequests().subList(0, Math.min(2, service.getFriendRequests().size()))) {
                JsonObject from = request.has("from") && request.get("from").isJsonObject()
                        ? request.getAsJsonObject("from") : new JsonObject();
                String name = value(from, "username");
                String requestId = value(request, "id");
                addButton("Accept  " + name, "✓", 24, requestY, 342, 38, VisualType.ROW, 0xFF1E9560,
                        b -> service.acceptFriendRequest(requestId).whenComplete((ignored, error) -> runOnUi(() -> init(Minecraft.getInstance(), width, height))));
                requestY += 44;
            }
        }
    }

    private void initChat() {
        addBackButton("Contacts");
        messageInput = createInput(24, 646, 266, 40, "Message…", 2000);
        addButton("Send", "↑", 298, 646, 68, 40, VisualType.PRIMARY, 0xFF2878F0, b -> sendCurrentMessage());
        addButton("Refresh", "↻", 310, 93, 56, 30, VisualType.PILL, 0x55FFFFFF, b -> {
            if (service != null) service.fetchMessages(selectedFriendId)
                    .whenComplete((ignored, error) -> runOnUi(() -> init(Minecraft.getInstance(), width, height)));
        });
    }

    private void initSettings() {
        addBackButton();
        backendInput = createInput(24, 157, 342, 40, "https://your-backend.example", 200);
        backendInput.setValue(service == null ? "https://czsksubsubtierlist.wispbyte.app" : service.getBaseUrl());
        addButton("Save backend URL", "✓", 24, 207, 342, 38, VisualType.PRIMARY, 0xFF2878F0, b -> {
            if (service != null) service.setBaseUrl(backendInput.getValue());
            navigate("Settings");
        });
        addButton("Notifications  " + (notifications ? "ON" : "OFF"), notifications ? "●" : "○",
                24, 265, 342, 38, VisualType.ROW, 0x45FFFFFF, b -> {
                    notifications = !notifications;
                    if (service != null) service.setNotificationsEnabled(notifications);
                    navigate("Settings");
                });
        for (int i = 0; i < WALLPAPER_NAMES.length; i++) {
            int x = 24 + (i % 2) * 174;
            int y = 365 + (i / 2) * 82;
            final int choice = i;
            addButton(WALLPAPER_NAMES[i], "", x, y, 168, 70, VisualType.WALLPAPER,
                    WALLPAPER_COLORS[i][1], b -> {
                        wallpaper = choice;
                        if (service != null) service.setWallpaper(choice);
                        navigate("Settings");
                    }, choice);
        }
        addButton("Profile", "●", 24, 550, 164, 40, VisualType.ROW, 0x45FFFFFF, b -> navigate("Profile"));
        addButton("Sign out", "↪", 202, 550, 164, 40, VisualType.ROW, 0x55FFFFFF, b -> {
            if (service != null) service.logout();
            navigate("Home");
        });
    }

    private void initProfile() {
        addBackButton();
        addButton("Sign out", "↪", 24, 550, 342, 44, VisualType.ROW, 0x55FFFFFF, b -> {
            if (service != null) service.logout();
            navigate("Home");
        });
    }

    private void initFaceTime() {
        addBackButton();
        if (service == null || !service.isAuthenticated()) {
            addButton("Sign in to use FaceTime", "", 24, 290, 342, 46, VisualType.PRIMARY, 0xFF2878F0, b -> navigate("Account"));
            return;
        }
        if (service.hasIncomingCall()) {
            addButton("Accept call", "✓", 24, 490, 164, 46, VisualType.PRIMARY, 0xFF20A45B, b -> service.acceptIncomingCall());
            addButton("Decline", "×", 202, 490, 164, 46, VisualType.PILL, 0xFFE34D59, b -> service.rejectIncomingCall());
        } else if (service.isCallPending() || service.isCallActive()) {
            addButton("End call", "×", 24, 490, 342, 46, VisualType.PILL, 0xFFE34D59, b -> service.endCall());
        } else {
            int y = 190;
            for (JsonObject friend : service.getFriends().subList(0, Math.min(8, service.getFriends().size()))) {
                String id = value(friend, "id");
                String name = value(friend, "username");
                addButton("Call  " + name, "☎", 24, y, 342, 42, VisualType.ROW, 0xFF20A45B,
                        b -> service.startCall(id, name));
                y += 50;
            }
        }
    }

    private void initSimplePage() {
        addBackButton();
        if ("Phone".equals(page)) {
            addButton("Open FaceTime", "☎", 24, 300, 342, 44, VisualType.PRIMARY, 0xFF20A45B, b -> navigate("FaceTime"));
        }
        if ("Camera".equals(page)) {
            addButton("Open Library", "▤", 24, 300, 342, 44, VisualType.PILL, 0x55FFFFFF, b -> navigate("Library"));
        }
    }

    private EditBox createInput(int x, int y, int w, int h, String hint, int maxLength) {
        EditBox input = new EditBox(font, x, y, w, h, Component.literal(hint));
        input.setMaxLength(maxLength);
        input.setHint(Component.literal(hint));
        input.setBordered(false);
        input.setTextColor(0xFFF7F8FC);
        input.setTextColorUneditable(0xFFADB6C8);
        addRenderableWidget(input);
        return input;
    }

    // ----------------------------- Actions / navigation -----------------------------

    private void authenticate(boolean register) {
        if (service == null || usernameInput == null || passwordInput == null) return;
        String username = usernameInput.getValue().trim();
        String password = passwordInput.getValue();
        var future = register ? service.register(username, password) : service.login(username, password);
        future.whenComplete((ignored, error) -> runOnUi(() -> {
            if (error == null) navigate("Home");
            else init(Minecraft.getInstance(), width, height);
        }));
    }

    private void sendCurrentMessage() {
        if (service == null || messageInput == null || messageInput.getValue().isBlank()) return;
        String text = messageInput.getValue().trim();
        messageInput.setValue("");
        service.sendMessage(selectedFriendId, text).whenComplete((ignored, error) -> runOnUi(() -> init(Minecraft.getInstance(), width, height)));
    }

    private void openApp(String app) {
        if (("Contacts".equals(app) || "Messages".equals(app) || "FaceTime".equals(app) || "Profile".equals(app))
                && (service == null || !service.isAuthenticated())) {
            navigate("Account");
            return;
        }
        switch (app) {
            case "Phone" -> navigate("Phone");
            case "Contacts" -> navigate("Contacts");
            case "Messages" -> navigate("Contacts");
            case "FaceTime" -> navigate("FaceTime");
            case "Clock" -> navigate("Clock");
            case "Camera" -> navigate("Camera");
            case "Library" -> navigate("Library");
            case "Settings" -> navigate("Settings");
            case "Profile" -> navigate("Profile");
            default -> navigate("Home");
        }
    }

    private void addBackButton() { addBackButton("Home"); }
    private void addBackButton(String destination) {
        addButton("", "‹", 22, 75, 74, 34, VisualType.PILL, 0x55FFFFFF, b -> navigate(destination));
    }

    private void addAppIcon(String label, String glyph, int color, int x, int y, Runnable action) {
        addButton(label, glyph, x, y, 78, 96, VisualType.APP, color, b -> action.run());
    }

    private void addDockIcon(String label, String glyph, int color, int x, int y, Runnable action) {
        addButton(label, glyph, x, y, 68, 64, VisualType.DOCK, color, b -> action.run());
    }

    private void addButton(String label, String glyph, int x, int y, int w, int h,
                           VisualType type, int color, Button.OnPress action) {
        addButton(label, glyph, x, y, w, h, type, color, action, -1);
    }

    private void addButton(String label, String glyph, int x, int y, int w, int h,
                           VisualType type, int color, Button.OnPress action, int data) {
        // The native button remains the input/focus target; its visual is replaced
        // by the custom renderer after super.render() draws the widget.
        Button hitTarget = Button.builder(Component.empty(), action).bounds(x, y, w, h).build();
        hitTarget.setAlpha(0.0F); // keep click/focus handling, hide the vanilla gray button skin
        addRenderableWidget(hitTarget);
        visualButtons.add(new VisualButton(x, y, w, h, label, glyph, color, type, data));
    }

    private void navigate(String next) {
        page = next;
        if ("Contacts".equals(next) && service != null)
            service.refreshAll().whenComplete((ignored, error) -> runOnUi(() -> init(Minecraft.getInstance(), width, height)));
        if ("Chat".equals(next) && service != null)
            service.fetchMessages(selectedFriendId).whenComplete((ignored, error) -> runOnUi(() -> init(Minecraft.getInstance(), width, height)));
        if (minecraft != null) init(minecraft, width, height);
    }

    private void openChat(String id, String name) {
        selectedFriendId = id;
        selectedFriendName = name;
        navigate("Chat");
    }

    private void runOnUi(Runnable action) {
        Minecraft.getInstance().execute(() -> {
            if (Minecraft.getInstance().screen == this) action.run();
        });
    }

    // ----------------------------- Rendering -----------------------------

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        graphics.fill(0, 0, width, height, 0x99060A14);
        float scale = uiScale();
        float left = uiLeft(scale);
        float top = uiTop(scale);
        int localMouseX = (int) localX(mouseX, scale);
        int localMouseY = (int) localY(mouseY, scale);

        graphics.pose().pushMatrix();
        graphics.pose().translate(left, top);
        graphics.pose().scale(scale, scale);

        drawPhoneShell(graphics);
        drawPageBackground(graphics);
        super.render(graphics, localMouseX, localMouseY, partialTick);
        drawVisualButtons(graphics, localMouseX, localMouseY);
        drawPageForeground(graphics);

        // iPhone-style home indicator is always at the bottom of the glass.
        drawRoundRect(graphics, 155, 720, 80, 5, 3, 0xDDF8F9FC);
        graphics.pose().popMatrix();
    }

    private void drawPhoneShell(GuiGraphics g) {
        // Soft shadow, titanium edge, black bezel and rounded screen.
        drawRoundRect(g, -8, -8, PHONE_WIDTH + 16, PHONE_HEIGHT + 16, 48, 0x4A000000);
        drawRoundRect(g, -4, -4, PHONE_WIDTH + 8, PHONE_HEIGHT + 8, 48, 0xFF07080B);
        drawRoundRect(g, 0, 0, PHONE_WIDTH, PHONE_HEIGHT, 44, 0xFF171922);
        drawWallpaper(g);

        // Glass shine and a subtle left/right bezel reflection.
        g.fillGradient(7, 48, 13, 690, 0x14FFFFFF, 0x00000000);
        g.fillGradient(377, 48, 383, 690, 0x00000000, 0x18FFFFFF);
        g.fill(12, 49, 378, 50, 0x22FFFFFF);

        // Status bar.
        g.drawString(font, LocalTime.now().format(CLOCK), 25, 19, 0xFFFFFFFF, false);
        g.drawString(font, "5G", 314, 19, 0xFFFFFFFF, false);
        drawWifi(g, 337, 21, 0xFFFFFFFF);
        drawBattery(g, 354, 15);

        // Dynamic Island.
        drawRoundRect(g, 142, 8, 106, 31, 16, 0xFF020306);
        drawRoundRect(g, 225, 15, 13, 13, 7, 0xFF101827);
        drawRoundRect(g, 228, 18, 7, 7, 4, 0xFF17385F);
    }

    private void drawWallpaper(GuiGraphics g) {
        int[] c = WALLPAPER_COLORS[Math.max(0, Math.min(WALLPAPER_COLORS.length - 1, wallpaper))];
        drawRoundRect(g, 6, 6, PHONE_WIDTH - 12, PHONE_HEIGHT - 12, 40, c[0]);
        g.fillGradient(10, 58, PHONE_WIDTH - 10, 370, c[0], c[1]);
        g.fillGradient(10, 350, PHONE_WIDTH - 10, PHONE_HEIGHT - 10, c[1], c[2]);
        switch (wallpaper) {
            case 0 -> {
                drawCircle(g, 302, 226, 150, 0x2C9F75D7);
                drawCircle(g, 80, 478, 170, 0x1A5C83C9);
                drawCircle(g, 304, 590, 135, 0x1BCA7CA7);
            }
            case 1 -> {
                drawCircle(g, 312, 230, 160, 0x3882E3F0);
                drawCircle(g, 58, 454, 155, 0x1C4CC7E8);
                drawCircle(g, 300, 604, 150, 0x1C52A7DA);
            }
            case 2 -> {
                drawCircle(g, 302, 210, 170, 0x44FFB277);
                drawCircle(g, 76, 490, 175, 0x25C45A99);
                drawCircle(g, 305, 590, 145, 0x22F38A5E);
            }
            case 3 -> {
                drawCircle(g, 307, 220, 160, 0x326ACB83);
                drawCircle(g, 72, 476, 170, 0x1C1AA37B);
                drawCircle(g, 310, 594, 145, 0x2361B78B);
            }
            default -> { }
        }
        // Dark translucent footer gives the dock enough contrast.
        g.fillGradient(8, 535, PHONE_WIDTH - 8, PHONE_HEIGHT - 8, 0x00000000, 0x45030A18);
    }

    private void drawPageBackground(GuiGraphics g) {
        if ("Home".equals(page)) {
            if (notifications) {
                drawRoundRect(g, 18, 72, 354, 72, 20, 0x72FFFFFF);
                drawRoundRect(g, 26, 81, 42, 42, 13, 0xFF2878F0);
                g.drawCenteredString(font, "M", 47, 96, 0xFFFFFFFF);
                g.drawString(font, "MINEPHONE", 80, 83, 0xFFDCE9FF, false);
                String headline = service != null && service.isAuthenticated()
                        ? "Welcome back, " + service.getUsername() : "Your phone is ready";
                g.drawString(font, clip(headline, 32), 80, 98, 0xFFFFFFFF, false);
                g.drawString(font, service != null && service.isAuthenticated()
                        ? "You're connected to MinePhone ID." : "Tap here to sign in and get started.", 80, 114, 0xFFE7ECF5, false);
                g.drawString(font, "now", 336, 83, 0xFFDCE2EC, false);
            }
            g.fill(25, 602, 365, 603, 0x22FFFFFF);
            drawRoundRect(g, 24, 555, 342, 42, 21, 0x75FFFFFF);
            g.drawString(font, "⌕", 40, 570, 0xFF4A5262, false);
            g.drawString(font, "Search", 64, 572, 0xFF4A5262, false);
            drawRoundRect(g, 18, 612, 354, 78, 24, 0x66FFFFFF);
        } else {
            drawRoundRect(g, 18, 67, 354, 620, 28, 0x26101827);
            g.drawString(font, "‹", 28, 76, 0xFFFFFFFF, false);
            g.drawCenteredString(font, pageTitle(), PHONE_WIDTH / 2, 82, 0xFFFFFFFF);
            g.drawRoundRect(22, 112, PHONE_WIDTH - 22, 113, 1, 0x22FFFFFF);
        }

        switch (page) {
            case "Account" -> {
                g.drawCenteredString(font, "Your MinePhone ID", PHONE_WIDTH / 2, 158, 0xFFFFFFFF);
                g.drawCenteredString(font, "Sign in or create a new account", PHONE_WIDTH / 2, 181, 0xFFE0E7F2);
                drawRoundRect(g, 26, 252, 338, 54, 15, 0x77333B4B);
                drawRoundRect(g, 26, 306, 338, 54, 15, 0x77333B4B);
                g.drawString(font, "USERNAME", 35, 239, 0xFFE1EAF8, false);
                g.drawString(font, "PASSWORD", 35, 293, 0xFFE1EAF8, false);
            }
            case "Contacts" -> {
                g.drawString(font, showingSearchResults ? "SEARCH RESULTS" : "YOUR CONTACTS", 26, 179, 0xFFE6EDF8, false);
                drawRoundRect(g, 24, 130, 244, 38, 18, 0x88333B4B);
                if (service != null && !showingSearchResults && service.getFriends().isEmpty())
                    g.drawCenteredString(font, "Search for a username to add a friend.", PHONE_WIDTH / 2, 375, 0xFFFFFFFF);
                if (service != null && showingSearchResults && service.getSearchResults().isEmpty())
                    g.drawCenteredString(font, "No matching users found.", PHONE_WIDTH / 2, 375, 0xFFFFFFFF);
            }
            case "Chat" -> {
                drawRoundRect(g, 24, 125, 342, 500, 20, 0x4A101827);
                drawRoundRect(g, 24, 646, 266, 40, 20, 0x88333B4B);
                List<JsonObject> history = service == null ? List.of() : service.getMessagesFor(selectedFriendId);
                int first = Math.max(0, history.size() - 13);
                int y = 145;
                for (int i = first; i < history.size(); i++) {
                    JsonObject msg = history.get(i);
                    boolean fromFriend = value(msg, "fromId").equals(selectedFriendId);
                    String text = clip(value(msg, "text"), 40);
                    int bubbleX = fromFriend ? 36 : 105;
                    int bubbleW = fromFriend ? 248 : 249;
                    drawRoundRect(g, bubbleX, y, bubbleW, 36, 16,
                            fromFriend ? 0x80414B5E : 0xFF2878F0);
                    g.drawString(font, text, bubbleX + 12, y + 13, 0xFFFFFFFF, false);
                    y += 43;
                }
                if (history.isEmpty()) g.drawCenteredString(font, "Start your conversation.", PHONE_WIDTH / 2, 365, 0xFFE4EAF4);
                if (service != null && !service.getLastError().isBlank())
                    g.drawCenteredString(font, clip(service.getLastError(), 43), PHONE_WIDTH / 2, 613, 0xFFFFB0B0);
            }
            case "Settings" -> {
                g.drawString(font, "SERVER CONNECTION", 26, 137, 0xFFE4EAF4, false);
                g.drawString(font, "NOTIFICATIONS", 26, 245, 0xFFE4EAF4, false);
                g.drawString(font, "WALLPAPER", 26, 340, 0xFFE4EAF4, false);
                g.drawString(font, "ACCOUNT", 26, 525, 0xFFE4EAF4, false);
                for (int i = 0; i < WALLPAPER_NAMES.length; i++) {
                    int x = 24 + (i % 2) * 174;
                    int y = 365 + (i / 2) * 82;
                    int[] colors = WALLPAPER_COLORS[i];
                    drawRoundRect(g, x, y, 168, 70, 15, colors[0]);
                    g.fillGradient(x + 2, y + 2, x + 166, y + 68, colors[1], colors[2]);
                    if (wallpaper == i) drawRoundRect(g, x + 143, y + 9, 17, 17, 9, 0xFF4ADE80);
                }
                drawRoundRect(g, 24, 157, 342, 40, 16, 0x88333B4B);
            }
            case "Profile" -> {
                drawCircle(g, PHONE_WIDTH / 2, 235, 62, 0xFF2878F0);
                g.drawCenteredString(font, "●", PHONE_WIDTH / 2, 229, 0xFFFFFFFF);
                String name = service == null ? "Not signed in" : service.getUsername();
                g.drawCenteredString(font, name.isBlank() ? "Not signed in" : name, PHONE_WIDTH / 2, 323, 0xFFFFFFFF);
                g.drawCenteredString(font, "MinePhone ID", PHONE_WIDTH / 2, 345, 0xFFE0E7F2);
                g.drawCenteredString(font, "Not yet verified by Microsoft/Minecraft", PHONE_WIDTH / 2, 385, 0xFFFFD18B);
                g.drawCenteredString(font, "Never reuse your Microsoft password.", PHONE_WIDTH / 2, 405, 0xFFFFD18B);
            }
            case "FaceTime" -> {
                g.drawCenteredString(font, "FaceTime", PHONE_WIDTH / 2, 145, 0xFFFFFFFF);
                g.drawCenteredString(font, "Voice and video calling", PHONE_WIDTH / 2, 170, 0xFFE4EAF4);
                if (service == null || !service.isAuthenticated()) {
                    g.drawCenteredString(font, "Sign in to use calling.", PHONE_WIDTH / 2, 365, 0xFFFFFFFF);
                } else if (service.hasIncomingCall()) {
                    drawCircle(g, PHONE_WIDTH / 2, 285, 58, 0xFF28A965);
                    g.drawCenteredString(font, "☎", PHONE_WIDTH / 2, 277, 0xFFFFFFFF);
                    g.drawCenteredString(font, "Incoming call from", PHONE_WIDTH / 2, 385, 0xFFE4EAF4);
                    g.drawCenteredString(font, clip(service.getIncomingCallerName(), 25), PHONE_WIDTH / 2, 405, 0xFFFFFFFF);
                } else if (service.isCallPending() || service.isCallActive()) {
                    drawCircle(g, PHONE_WIDTH / 2, 285, 58, 0xFF2878F0);
                    g.drawCenteredString(font, "☎", PHONE_WIDTH / 2, 277, 0xFFFFFFFF);
                    g.drawCenteredString(font, clip(service.getCallPeerName(), 25), PHONE_WIDTH / 2, 385, 0xFFFFFFFF);
                    g.drawCenteredString(font, service.getCallState(), PHONE_WIDTH / 2, 405, 0xFFE4EAF4);
                } else {
                    g.drawCenteredString(font, "Choose a contact to call", PHONE_WIDTH / 2, 207, 0xFFE4EAF4);
                    if (service.getFriends().isEmpty())
                        g.drawCenteredString(font, "Add a friend in Contacts first.", PHONE_WIDTH / 2, 365, 0xFFFFFFFF);
                }
                g.drawCenteredString(font, "Signalling only in this build — audio is not enabled yet.", PHONE_WIDTH / 2, 575, 0xFFFFD18B);
            }
            case "Clock" -> {
                drawCircle(g, PHONE_WIDTH / 2, 330, 112, 0xBFFFFFFF);
                drawCircle(g, PHONE_WIDTH / 2, 330, 104, 0xFF1A2130);
                g.drawCenteredString(font, LocalTime.now().format(CLOCK), PHONE_WIDTH / 2, 316, 0xFFFFFFFF);
                g.drawCenteredString(font, "LOCAL TIME", PHONE_WIDTH / 2, 343, 0xFFD8E1F0);
            }
            case "Camera" -> {
                drawRoundRect(g, 58, 205, 274, 230, 28, 0xFF222A38);
                drawCircle(g, PHONE_WIDTH / 2, 320, 82, 0xFF4E5B70);
                drawCircle(g, PHONE_WIDTH / 2, 320, 58, 0xFF101722);
                drawCircle(g, PHONE_WIDTH / 2, 320, 33, 0xFF345D86);
                g.drawCenteredString(font, "Camera integration is not available yet.", PHONE_WIDTH / 2, 470, 0xFFE4EAF4);
            }
            case "Library" -> {
                g.drawCenteredString(font, "Your library", PHONE_WIDTH / 2, 225, 0xFFFFFFFF);
                g.drawCenteredString(font, "Screenshots and saved media will appear here.", PHONE_WIDTH / 2, 250, 0xFFE4EAF4);
            }
            case "Phone" -> {
                g.drawCenteredString(font, "Recent calls", PHONE_WIDTH / 2, 225, 0xFFFFFFFF);
                g.drawCenteredString(font, "Use FaceTime to call a MinePhone contact.", PHONE_WIDTH / 2, 250, 0xFFE4EAF4);
            }
            default -> { }
        }
    }

    private void drawPageForeground(GuiGraphics g) {
        if ("Home".equals(page)) {
            if (service != null && !service.getLastError().isBlank())
                g.drawCenteredString(font, clip(service.getLastError(), 45), PHONE_WIDTH / 2, 520, 0xFFFFB0B0);
            else if (service != null && !service.getStatus().isBlank())
                g.drawCenteredString(font, clip(service.getStatus(), 45), PHONE_WIDTH / 2, 520, 0xFFDDE7F5);
        } else if ("Account".equals(page)) {
            if (service != null) {
                String error = service.getLastError();
                if (!error.isBlank()) g.drawCenteredString(font, clip(error, 46), PHONE_WIDTH / 2, 452, 0xFFFFB0B0);
                else g.drawCenteredString(font, clip(service.getStatus(), 46), PHONE_WIDTH / 2, 452, 0xFFDDE7F5);
            }
        } else if ("Settings".equals(page) && service != null) {
            g.drawCenteredString(font, clip(service.getStatus(), 45), PHONE_WIDTH / 2, 625, 0xFFDDE7F5);
            if (!service.getLastError().isBlank())
                g.drawCenteredString(font, clip(service.getLastError(), 45), PHONE_WIDTH / 2, 641, 0xFFFFB0B0);
        }
    }

    private void drawVisualButtons(GuiGraphics g, int mouseX, int mouseY) {
        for (VisualButton button : visualButtons) {
            boolean hovered = mouseX >= button.x() && mouseX <= button.x() + button.width()
                    && mouseY >= button.y() && mouseY <= button.y() + button.height();
            int color = button.color();
            switch (button.type()) {
                case APP -> {
                    if (hovered) drawRoundRect(g, button.x() - 5, button.y() - 3,
                            button.width() + 10, button.height() + 4, 15, 0x22FFFFFF);
                    int ix = button.x() + 9;
                    int iy = button.y() + 2;
                    drawRoundRect(g, ix, iy + 3, 60, 60, 16, 0x55000000);
                    drawRoundRect(g, ix, iy, 60, 60, 16, hovered ? lighten(color, 18) : color);
                    g.fillGradient(ix + 2, iy + 2, ix + 58, iy + 29, 0x33FFFFFF, 0x00FFFFFF);
                    g.drawCenteredString(font, button.glyph(), ix + 30, iy + 19, 0xFFFFFFFF);
                    g.drawCenteredString(font, button.label(), button.x() + button.width() / 2,
                            button.y() + 72, 0xFFFFFFFF);
                }
                case DOCK -> {
                    drawRoundRect(g, button.x(), button.y(), 60, 60, 16, color);
                    g.fillGradient(button.x() + 2, button.y() + 2, button.x() + 58, button.y() + 26,
                            0x35FFFFFF, 0x00FFFFFF);
                    g.drawCenteredString(font, button.glyph(), button.x() + 30, button.y() + 19, 0xFFFFFFFF);
                }
                case PRIMARY -> {
                    drawRoundRect(g, button.x(), button.y(), button.width(), button.height(), 16,
                            hovered ? lighten(color, 16) : color);
                    if (!button.glyph().isBlank()) g.drawString(font, button.glyph(), button.x() + 12,
                            button.y() + (button.height() - 8) / 2, 0xFFFFFFFF, false);
                    g.drawCenteredString(font, button.label(), button.x() + button.width() / 2,
                            button.y() + (button.height() - 8) / 2, 0xFFFFFFFF);
                }
                case ROW -> {
                    drawRoundRect(g, button.x(), button.y(), button.width(), button.height(), 14,
                            hovered ? 0x88FFFFFF : 0x59FFFFFF);
                    if (!button.glyph().isBlank()) {
                        int tint = color;
                        drawRoundRect(g, button.x() + 8, button.y() + 7, 26, 26, 9, tint);
                        g.drawCenteredString(font, button.glyph(), button.x() + 21, button.y() + 15, 0xFFFFFFFF);
                    }
                    g.drawString(font, clip(button.label(), 34), button.x() + 44,
                            button.y() + (button.height() - 8) / 2, 0xFFFFFFFF, false);
                    g.drawString(font, "›", button.x() + button.width() - 19,
                            button.y() + (button.height() - 8) / 2, 0xFFDDE5F2, false);
                }
                case WALLPAPER -> {
                    int[] c = WALLPAPER_COLORS[Math.max(0, Math.min(3, button.data()))];
                    drawRoundRect(g, button.x(), button.y(), button.width(), button.height(), 15, c[0]);
                    g.fillGradient(button.x() + 2, button.y() + 2, button.x() + button.width() - 2,
                            button.y() + button.height() - 2, c[1], c[2]);
                    g.drawString(font, button.label(), button.x() + 12, button.y() + button.height() - 17,
                            0xFFFFFFFF, false);
                    if (wallpaper == button.data()) {
                        drawRoundRect(g, button.x() + button.width() - 28, button.y() + 8, 18, 18, 9, 0xFF4ADE80);
                        g.drawCenteredString(font, "✓", button.x() + button.width() - 19,
                                button.y() + 13, 0xFF10251A);
                    }
                }
                case PILL -> {
                    drawRoundRect(g, button.x(), button.y(), button.width(), button.height(), button.height() / 2,
                            hovered ? 0xAAFFFFFF : color);
                    if (!button.glyph().isBlank()) g.drawString(font, button.glyph(), button.x() + 12,
                            button.y() + (button.height() - 8) / 2, 0xFFFFFFFF, false);
                    g.drawCenteredString(font, button.label(), button.x() + button.width() / 2,
                            button.y() + (button.height() - 8) / 2, 0xFFFFFFFF);
                }
                case BANNER, GLASS -> {
                    // The surfaces are drawn in drawPageBackground; the transparent
                    // native button only provides a clickable hit area.
                }
            }
        }
    }

    private String pageTitle() {
        if ("Chat".equals(page)) return selectedFriendName;
        return switch (page) {
            case "Account" -> "MinePhone ID";
            case "Contacts" -> "Contacts";
            case "Settings" -> "Settings";
            case "Profile" -> "Profile";
            case "FaceTime" -> "FaceTime";
            case "Clock" -> "Clock";
            case "Camera" -> "Camera";
            case "Library" -> "Library";
            case "Phone" -> "Phone";
            default -> "MinePhone";
        };
    }

    private void drawWifi(GuiGraphics g, int x, int y, int color) {
        g.fill(x + 1, y + 1, x + 13, y + 3, color);
        g.fill(x + 3, y + 4, x + 11, y + 6, color);
        g.fill(x + 5, y + 7, x + 9, y + 9, color);
        g.fill(x + 7, y + 11, x + 9, y + 13, color);
    }

    private void drawBattery(GuiGraphics g, int x, int y) {
        drawRoundRect(g, x, y, 19, 11, 3, 0xFFFFFFFF);
        g.fill(x + 2, y + 2, x + 15, y + 9, 0xFF1FA95A);
        g.fill(x + 19, y + 3, x + 21, y + 8, 0xFFFFFFFF);
    }

    private void drawCircle(GuiGraphics g, int cx, int cy, int radius, int color) {
        for (int dy = -radius; dy <= radius; dy++) {
            int dx = (int) Math.sqrt((double) radius * radius - (double) dy * dy);
            g.fill(cx - dx, cy + dy, cx + dx + 1, cy + dy + 1, color);
        }
    }

    private void drawRoundRect(GuiGraphics g, int x, int y, int w, int h, int radius, int color) {
        if (w <= 0 || h <= 0) return;
        int r = Math.max(0, Math.min(radius, Math.min(w, h) / 2));
        if (r == 0) { g.fill(x, y, x + w, y + h, color); return; }
        g.fill(x + r, y, x + w - r, y + h, color);
        g.fill(x, y + r, x + w, y + h - r, color);
        for (int row = 0; row < r; row++) {
            int dy = r - row;
            int dx = r - (int) Math.sqrt(Math.max(0, r * r - dy * dy));
            g.fill(x + dx, y + row, x + w - dx, y + row + 1, color);
            g.fill(x + dx, y + h - row - 1, x + w - dx, y + h - row, color);
        }
    }

    private int lighten(int color, int amount) {
        int a = (color >>> 24) & 0xFF;
        int r = Math.min(255, ((color >>> 16) & 0xFF) + amount);
        int g = Math.min(255, ((color >>> 8) & 0xFF) + amount);
        int b = Math.min(255, (color & 0xFF) + amount);
        return (a << 24) | (r << 16) | (g << 8) | b;
    }

    private static String value(JsonObject object, String key) {
        try {
            return object != null && object.has(key) && !object.get(key).isJsonNull()
                    ? object.get(key).getAsString() : "";
        } catch (RuntimeException ignored) { return ""; }
    }

    private String clip(String value, int max) {
        if (value == null) return "";
        return value.length() <= max ? value : value.substring(0, max - 1) + "…";
    }

    // Translate input coordinates back into the phone's logical canvas so
    // buttons, text fields and hover states remain aligned at every GUI scale.
    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubled) {
        float scale = uiScale();
        MouseButtonEvent localEvent = new MouseButtonEvent(
                localX(event.x(), scale), localY(event.y(), scale), event.buttonInfo());
        return super.mouseClicked(localEvent, doubled);
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        float scale = uiScale();
        MouseButtonEvent localEvent = new MouseButtonEvent(
                localX(event.x(), scale), localY(event.y(), scale), event.buttonInfo());
        return super.mouseReleased(localEvent);
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dragX, double dragY) {
        float scale = uiScale();
        MouseButtonEvent localEvent = new MouseButtonEvent(
                localX(event.x(), scale), localY(event.y(), scale), event.buttonInfo());
        return super.mouseDragged(localEvent, dragX / scale, dragY / scale);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double horizontalAmount, double verticalAmount) {
        float scale = uiScale();
        return super.mouseScrolled(localX(mouseX, scale), localY(mouseY, scale), horizontalAmount, verticalAmount);
    }

    @Override
    public boolean keyPressed(KeyEvent input) {
        if (input.key() == 256) {
            if (!"Home".equals(page)) navigate("Home");
            else onClose();
            return true;
        }
        return super.keyPressed(input);
    }

    @Override
    public boolean isPauseScreen() { return false; }
}
