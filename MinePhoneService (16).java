package dev.minephone.client.network;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

/** Client networking for the MinePhone account and messaging service. */
public final class MinePhoneService {
    private static final Gson GSON = new Gson();
    private static final int MAX_MESSAGES = 300;
    private static final ScheduledExecutorService NETWORK_TIMER = Executors.newSingleThreadScheduledExecutor(task -> {
        Thread thread = new Thread(task, "MinePhone-Network");
        thread.setDaemon(true);
        return thread;
    });

    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(8))
            .version(HttpClient.Version.HTTP_1_1)
            .build();
    private final Path configFile = FabricLoader.getInstance().getConfigDir().resolve("minephone.json");
    private final CopyOnWriteArrayList<JsonObject> friends = new CopyOnWriteArrayList<>();
    private final CopyOnWriteArrayList<JsonObject> searchResults = new CopyOnWriteArrayList<>();
    private final CopyOnWriteArrayList<JsonObject> friendRequests = new CopyOnWriteArrayList<>();
    private final CopyOnWriteArrayList<JsonObject> messages = new CopyOnWriteArrayList<>();
    private final AtomicBoolean connecting = new AtomicBoolean(false);
    private final AtomicInteger reconnectAttempts = new AtomicInteger(0);

    private volatile ScheduledFuture<?> keepAliveTask;
    private volatile ScheduledFuture<?> reconnectTask;
    private volatile String baseUrl = "https://czsksubsubtierlist.wispbyte.app";
    private volatile String token = "";
    private volatile String username = "";
    private volatile String status = "Not connected";
    private volatile String lastError = "";
    private volatile int wallpaper = 0;
    private volatile boolean notificationsEnabled = true;
    private volatile WebSocket webSocket;
    private volatile String currentCallId = "";
    private volatile String callPeerId = "";
    private volatile String callPeerName = "";
    private volatile String incomingCallId = "";
    private volatile String incomingCallerId = "";
    private volatile String incomingCallerName = "";
    private volatile String callState = "Idle";
    private volatile Consumer<byte[]> audioFrameHandler;

    public MinePhoneService() {
        loadConfig();
        if (!token.isBlank()) {
            status = "Saved MinePhone session";
            connectWebSocket();
            refreshAll();
        }
    }

    public String getBaseUrl() { return baseUrl; }
    public String getUsername() { return username; }
    public int getWallpaper() { return wallpaper; }
    public boolean areNotificationsEnabled() { return notificationsEnabled; }

    public synchronized void setWallpaper(int value) {
        wallpaper = Math.max(0, Math.min(3, value));
        saveConfig();
    }

    public synchronized void setNotificationsEnabled(boolean value) {
        notificationsEnabled = value;
        saveConfig();
    }
    public String getStatus() { return status; }
    public String getLastError() { return lastError; }
    public boolean isAuthenticated() { return !token.isBlank(); }
    public String getCallState() { return callState; }
    public String getCallPeerName() { return callPeerName; }
    public String getIncomingCallerName() { return incomingCallerName; }
    public boolean hasIncomingCall() { return !incomingCallId.isBlank(); }
    public boolean isCallActive() { return "In call".equals(callState) && !currentCallId.isBlank(); }
    public boolean isCallPending() { return ("Calling".equals(callState) || "Ringing".equals(callState)) && !currentCallId.isBlank(); }

    public void startCall(String userId, String name) {
        if (!isAuthenticated()) { setError("Sign in before starting a call."); return; }
        if (webSocket == null) { setError("Live connection is not ready. Try again in a moment."); connectWebSocket(); return; }
        callPeerId = userId;
        callPeerName = name;
        callState = "Calling";
        JsonObject packet = new JsonObject();
        packet.addProperty("type", "call_start");
        packet.addProperty("toId", userId);
        sendWebSocketPacket(packet);
    }

    public void acceptIncomingCall() {
        if (incomingCallId.isBlank()) return;
        currentCallId = incomingCallId;
        JsonObject packet = new JsonObject();
        packet.addProperty("type", "call_accept");
        packet.addProperty("callId", incomingCallId);
        incomingCallId = "";
        callState = "Connecting";
        sendWebSocketPacket(packet);
    }

    public void rejectIncomingCall() {
        if (incomingCallId.isBlank()) return;
        JsonObject packet = new JsonObject();
        packet.addProperty("type", "call_reject");
        packet.addProperty("callId", incomingCallId);
        sendWebSocketPacket(packet);
        clearCallState("Call declined");
    }

    public void endCall() {
        String callId = currentCallId.isBlank() ? incomingCallId : currentCallId;
        boolean shouldSignal = !callId.isBlank() || "Calling".equals(callState) || "Ringing".equals(callState) || "Connecting".equals(callState);
        if (shouldSignal) {
            JsonObject packet = new JsonObject();
            packet.addProperty("type", "call_end");
            if (!callId.isBlank()) packet.addProperty("callId", callId);
            sendWebSocketPacket(packet);
        }
        clearCallState("Call ended");
    }

    public void setAudioFrameHandler(Consumer<byte[]> handler) { audioFrameHandler = handler; }

    public void sendAudioFrame(byte[] frame) {
        WebSocket socket = webSocket;
        if (socket == null || !isCallActive() || frame == null || frame.length == 0 || frame.length > 2048) return;
        socket.sendBinary(java.nio.ByteBuffer.wrap(frame), true).whenComplete((ignored, error) -> {
            if (error != null) setError("Audio send failed: " + rootMessage(error));
        });
    }

    private void sendWebSocketPacket(JsonObject packet) {
        WebSocket socket = webSocket;
        if (socket == null || socket.isOutputClosed()) {
            setError("Live connection is not available.");
            return;
        }
        socket.sendText(GSON.toJson(packet), true).whenComplete((ignored, error) -> {
            if (error != null) setError("Live request failed: " + rootMessage(error));
        });
    }

    private void clearCallState(String label) {
        currentCallId = "";
        callPeerId = "";
        incomingCallId = "";
        incomingCallerId = "";
        incomingCallerName = "";
        callState = label;
    }
    public List<JsonObject> getFriends() { return List.copyOf(friends); }
    public List<JsonObject> getSearchResults() { return List.copyOf(searchResults); }
    public List<JsonObject> getFriendRequests() { return List.copyOf(friendRequests); }

    public List<JsonObject> getMessagesFor(String peerId) {
        return messages.stream()
                .filter(m -> peerId.equals(string(m, "fromId")) || peerId.equals(string(m, "toId")))
                .sorted(Comparator.comparing(m -> string(m, "createdAt")))
                .toList();
    }

    public synchronized void setBaseUrl(String value) {
        String normalized = value == null ? "" : value.trim().replaceAll("/+$", "");
        if (!(normalized.startsWith("http://") || normalized.startsWith("https://"))) {
            lastError = "Backend URL must start with http:// or https://";
            return;
        }
        WebSocket oldSocket = webSocket;
        webSocket = null;
        if (oldSocket != null) oldSocket.sendClose(WebSocket.NORMAL_CLOSURE, "backend changed");
        connecting.set(false);
        baseUrl = normalized;
        saveConfig();
        status = "Backend set to " + baseUrl;
        lastError = "";
        connectWebSocket();
    }

    public CompletableFuture<Void> register(String name, String password) {
        JsonObject body = new JsonObject();
        body.addProperty("username", name);
        body.addProperty("password", password);
        return api("POST", "/api/register", body, false).thenAccept(this::acceptAuth);
    }

    public CompletableFuture<Void> login(String name, String password) {
        JsonObject body = new JsonObject();
        body.addProperty("username", name);
        body.addProperty("password", password);
        return api("POST", "/api/login", body, false).thenAccept(this::acceptAuth);
    }

    private void acceptAuth(JsonObject response) {
        WebSocket oldSocket = webSocket;
        webSocket = null;
        if (oldSocket != null) oldSocket.sendClose(WebSocket.NORMAL_CLOSURE, "account changed");
        connecting.set(false);
        token = string(response, "token");
        JsonObject user = object(response, "user");
        username = string(user, "username");
        lastError = "";
        status = "Signed in as " + username;
        saveConfig();
        connectWebSocket();
        refreshAll();
    }

    public synchronized void logout() {
        if (!token.isBlank()) api("POST", "/api/logout", new JsonObject(), true);
        token = "";
        username = "";
        friends.clear();
        searchResults.clear();
        friendRequests.clear();
        messages.clear();
        clearCallState("Signed out");
        audioFrameHandler = null;
        WebSocket current = webSocket;
        webSocket = null;
        if (current != null) current.sendClose(WebSocket.NORMAL_CLOSURE, "logout");
        status = "Signed out";
        saveConfig();
    }

    public CompletableFuture<Void> refreshAll() {
        if (!isAuthenticated()) return CompletableFuture.completedFuture(null);
        return CompletableFuture.allOf(refreshFriends(), refreshFriendRequests());
    }

    public CompletableFuture<Void> refreshFriends() {
        return api("GET", "/api/friends", null, true)
                .thenAccept(response -> replace(friends, array(response, "friends")));
    }

    public CompletableFuture<Void> refreshFriendRequests() {
        return api("GET", "/api/friend-requests", null, true)
                .thenAccept(response -> replace(friendRequests, array(response, "requests")));
    }

    public CompletableFuture<Void> searchUsers(String query) {
        String encoded = URLEncoder.encode(query == null ? "" : query.trim(), StandardCharsets.UTF_8);
        return api("GET", "/api/users/search?q=" + encoded, null, true)
                .thenAccept(response -> replace(searchResults, array(response, "users")));
    }

    public CompletableFuture<Void> requestFriend(String userId) {
        JsonObject body = new JsonObject();
        body.addProperty("userId", userId);
        return api("POST", "/api/friends/request", body, true).thenAccept(ignored -> {
            lastError = "";
            status = "Friend request sent";
        });
    }

    public CompletableFuture<Void> acceptFriendRequest(String requestId) {
        JsonObject body = new JsonObject();
        body.addProperty("requestId", requestId);
        return api("POST", "/api/friends/accept", body, true).thenAccept(ignored -> refreshAll());
    }

    public CompletableFuture<Void> fetchMessages(String peerId) {
        return api("GET", "/api/messages?with=" + URLEncoder.encode(peerId, StandardCharsets.UTF_8), null, true)
                .thenAccept(response -> {
                    for (var element : array(response, "messages")) {
                        if (element.isJsonObject()) upsertMessage(element.getAsJsonObject());
                    }
                });
    }

    public CompletableFuture<Void> sendMessage(String peerId, String text) {
        JsonObject body = new JsonObject();
        body.addProperty("toId", peerId);
        body.addProperty("text", text);
        return api("POST", "/api/messages", body, true).thenAccept(response -> {
            JsonObject message = object(response, "message");
            if (message != null) upsertMessage(message);
        });
    }

    private CompletableFuture<JsonObject> api(String method, String path, JsonObject body, boolean authenticated) {
        try {
            HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(baseUrl + "/minephone" + path))
                    .timeout(Duration.ofSeconds(12))
                    .header("Accept", "application/json")
                    .header("Content-Type", "application/json");
            if (authenticated && !token.isBlank()) builder.header("Authorization", "Bearer " + token);
            if ("GET".equals(method)) builder.GET();
            else builder.method(method, HttpRequest.BodyPublishers.ofString(body == null ? "{}" : GSON.toJson(body)));
            status = "Contacting MinePhone server…";
            return http.sendAsync(builder.build(), HttpResponse.BodyHandlers.ofString())
                    .thenApply(response -> {
                        JsonObject json = parse(response.body());
                        if (response.statusCode() < 200 || response.statusCode() >= 300) {
                            String error = string(json, "error");
                            throw new CompletionException(new IOException(error.isBlank() ? "HTTP " + response.statusCode() : error));
                        }
                        lastError = "";
                        status = "Connected to " + baseUrl;
                        return json;
                    }).whenComplete((result, error) -> {
                        if (error != null) setError(rootMessage(error));
                    });
        } catch (Exception error) {
            setError(error.getMessage());
            return CompletableFuture.failedFuture(error);
        }
    }

    private void connectWebSocket() {
        if (token.isBlank() || webSocket != null || !connecting.compareAndSet(false, true)) return;
        try {
            String wsUrl = baseUrl.replaceFirst("^https://", "wss://").replaceFirst("^http://", "ws://") + "/minephone/ws";
            http.newWebSocketBuilder().connectTimeout(Duration.ofSeconds(8))
                    .buildAsync(URI.create(wsUrl), new WebSocket.Listener() {
                        private final StringBuilder fragments = new StringBuilder();

                        @Override public void onOpen(WebSocket socket) {
                            MinePhoneService.this.webSocket = socket;
                            connecting.set(false);
                            reconnectAttempts.set(0);
                            startKeepAlive(socket);
                            JsonObject auth = new JsonObject();
                            auth.addProperty("type", "auth");
                            auth.addProperty("token", MinePhoneService.this.token);
                            socket.sendText(GSON.toJson(auth), true);
                            socket.request(1);
                        }

                        @Override public java.util.concurrent.CompletionStage<?> onText(WebSocket socket, CharSequence data, boolean last) {
                            fragments.append(data);
                            if (last) {
                                handleSocketPacket(parse(fragments.toString()));
                                fragments.setLength(0);
                            }
                            socket.request(1);
                            return null;
                        }

                        @Override public java.util.concurrent.CompletionStage<?> onBinary(WebSocket socket, java.nio.ByteBuffer data, boolean last) {
                            byte[] frame = new byte[data.remaining()];
                            data.get(frame);
                            Consumer<byte[]> handler = audioFrameHandler;
                            if (handler != null && isCallActive()) handler.accept(frame);
                            socket.request(1);
                            return null;
                        }

                        @Override public void onError(WebSocket socket, Throwable error) {
                            setError("Live connection: " + rootMessage(error));
                            connecting.set(false);
                            stopKeepAlive();
                            if (MinePhoneService.this.webSocket == socket) MinePhoneService.this.webSocket = null;
                            scheduleReconnect();
                        }

                        @Override public java.util.concurrent.CompletionStage<?> onClose(WebSocket socket, int statusCode, String reason) {
                            connecting.set(false);
                            stopKeepAlive();
                            if (MinePhoneService.this.webSocket == socket) MinePhoneService.this.webSocket = null;
                            if (!currentCallId.isBlank() || !incomingCallId.isBlank()) clearCallState("Call disconnected");
                            if (statusCode == 4401) {
                                token = "";
                                saveConfig();
                                setError("Session expired. Please sign in again.");
                            } else if (isAuthenticated()) {
                                status = "Live connection closed; reconnecting…";
                                scheduleReconnect();
                            }
                            return null;
                        }
                    }).whenComplete((socket, error) -> {
                        connecting.set(false);
                        if (error != null) {
                            setError("Live connection failed: " + rootMessage(error));
                            scheduleReconnect();
                        }
                    });
        } catch (Exception error) {
            connecting.set(false);
            setError("Live connection failed: " + error.getMessage());
            scheduleReconnect();
        }
    }

    private synchronized void startKeepAlive(WebSocket socket) {
        stopKeepAlive();
        keepAliveTask = NETWORK_TIMER.scheduleAtFixedRate(() -> {
            if (!isAuthenticated() || webSocket != socket || socket.isOutputClosed()) {
                stopKeepAlive();
                return;
            }
            socket.sendText("{\"type\":\"ping\"}", true)
                    .exceptionally(error -> {
                        setError("Live connection: " + rootMessage(error));
                        scheduleReconnect();
                        return null;
                    });
        }, 20, 20, TimeUnit.SECONDS);
    }

    private synchronized void stopKeepAlive() {
        if (keepAliveTask != null) {
            keepAliveTask.cancel(false);
            keepAliveTask = null;
        }
    }

    private synchronized void scheduleReconnect() {
        if (!isAuthenticated() || (reconnectTask != null && !reconnectTask.isDone())) return;
        int attempt = reconnectAttempts.getAndIncrement();
        long delaySeconds = Math.min(30L, 1L << Math.min(attempt, 5));
        reconnectTask = NETWORK_TIMER.schedule(() -> {
            if (isAuthenticated() && webSocket == null) connectWebSocket();
        }, delaySeconds, TimeUnit.SECONDS);
    }

    private void handleSocketPacket(JsonObject packet) {
        String type = string(packet, "type");
        switch (type) {
            case "ready" -> status = "Live messaging connected";
            case "message" -> {
                JsonObject message = object(packet, "message");
                if (message != null) upsertMessage(message);
            }
            case "friend_request" -> refreshFriendRequests();
            case "friend_added" -> refreshFriends();
            case "presence" -> {
                String id = string(packet, "userId");
                boolean online = packet.has("online") && packet.get("online").getAsBoolean();
                for (JsonObject friend : friends) {
                    if (id.equals(string(friend, "id"))) friend.addProperty("online", online);
                }
            }
            case "presence_snapshot" -> {
                java.util.Set<String> onlineIds = new java.util.HashSet<>();
                JsonArray online = array(packet, "onlineUserIds");
                online.forEach(id -> onlineIds.add(id.getAsString()));
                for (JsonObject friend : friends) friend.addProperty("online", onlineIds.contains(string(friend, "id")));
            }
            case "call_invite" -> {
                incomingCallId = string(packet, "callId");
                JsonObject from = object(packet, "from");
                incomingCallerId = string(from, "id");
                incomingCallerName = string(from, "username");
                callPeerId = incomingCallerId;
                callPeerName = incomingCallerName;
                callState = "Incoming call";
            }
            case "call_ringing" -> {
                currentCallId = string(packet, "callId");
                JsonObject to = object(packet, "to");
                callPeerId = string(to, "id");
                callPeerName = string(to, "username");
                callState = "Ringing";
            }
            case "call_active" -> {
                currentCallId = string(packet, "callId");
                incomingCallId = "";
                incomingCallerId = "";
                incomingCallerName = "";
                JsonObject peer = object(packet, "peer");
                callPeerId = string(peer, "id");
                callPeerName = string(peer, "username");
                callState = "In call";
                lastError = "";
            }
            case "call_rejected" -> clearCallState("Call declined");
            case "call_ended" -> clearCallState("Call ended");
            case "call_error" -> {
                clearCallState("Call unavailable");
                setError(string(packet, "error"));
            }
            default -> { }
        }
    }

    private void upsertMessage(JsonObject message) {
        String id = string(message, "id");
        if (id.isBlank()) return;
        messages.removeIf(existing -> id.equals(string(existing, "id")));
        messages.add(message.deepCopy());
        messages.sort(Comparator.comparing(m -> string(m, "createdAt")));
        while (messages.size() > MAX_MESSAGES) messages.removeFirst();
    }

    private void loadConfig() {
        try {
            if (!Files.exists(configFile)) return;
            JsonObject config = parse(Files.readString(configFile));
            String savedUrl = string(config, "backendUrl");
            if (!savedUrl.isBlank()) baseUrl = savedUrl;
            token = string(config, "token");
            username = string(config, "username");
            if (config.has("wallpaper") && config.get("wallpaper").isJsonPrimitive())
                wallpaper = Math.max(0, Math.min(3, config.get("wallpaper").getAsInt()));
            if (config.has("notificationsEnabled") && config.get("notificationsEnabled").isJsonPrimitive())
                notificationsEnabled = config.get("notificationsEnabled").getAsBoolean();
        } catch (Exception error) {
            lastError = "Could not read MinePhone config: " + error.getMessage();
        }
    }

    private synchronized void saveConfig() {
        try {
            Files.createDirectories(configFile.getParent());
            JsonObject config = new JsonObject();
            config.addProperty("backendUrl", baseUrl);
            config.addProperty("token", token);
            config.addProperty("username", username);
            config.addProperty("wallpaper", wallpaper);
            config.addProperty("notificationsEnabled", notificationsEnabled);
            Files.writeString(configFile, GSON.toJson(config));
            try {
                Files.setPosixFilePermissions(configFile, java.nio.file.attribute.PosixFilePermissions.fromString("rw-------"));
            } catch (UnsupportedOperationException ignored) {
                // Windows uses the current user's profile ACL.
            }
        } catch (IOException error) {
            lastError = "Could not save config: " + error.getMessage();
        }
    }

    private static void replace(CopyOnWriteArrayList<JsonObject> target, JsonArray source) {
        target.clear();
        if (source != null) source.forEach(element -> { if (element.isJsonObject()) target.add(element.getAsJsonObject().deepCopy()); });
    }
    private static JsonArray array(JsonObject object, String key) {
        return object != null && object.has(key) && object.get(key).isJsonArray() ? object.getAsJsonArray(key) : new JsonArray();
    }
    private static JsonObject object(JsonObject object, String key) {
        return object != null && object.has(key) && object.get(key).isJsonObject() ? object.getAsJsonObject(key) : null;
    }
    private static String string(JsonObject object, String key) {
        try { return object != null && object.has(key) && !object.get(key).isJsonNull() ? object.get(key).getAsString() : ""; }
        catch (RuntimeException ignored) { return ""; }
    }
    private static JsonObject parse(String json) {
        try {
            var element = JsonParser.parseString(json == null || json.isBlank() ? "{}" : json);
            return element.isJsonObject() ? element.getAsJsonObject() : new JsonObject();
        } catch (RuntimeException ignored) { return new JsonObject(); }
    }
    private static String rootMessage(Throwable error) {
        Throwable current = error;
        while (current.getCause() != null) current = current.getCause();
        return current.getMessage() == null ? current.getClass().getSimpleName() : current.getMessage();
    }
    private void setError(String error) {
        lastError = error == null || error.isBlank() ? "Unknown network error" : error;
        status = "Connection error";
    }
}
