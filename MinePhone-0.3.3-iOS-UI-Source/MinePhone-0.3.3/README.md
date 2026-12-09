# MinePhone 0.3.3 — iOS-inspired UI update

Client-side Fabric mod for Minecraft Java 1.21.11. The phone opens with **P**.

## UI update 0.3.3

- Tall, centered smartphone frame with rounded bezel and glass-like panels.
- iPhone-inspired status bar, Dynamic Island-style notch, real local clock and home indicator.
- Four first-row app icons (Phone, Contacts, FaceTime, Clock), second-row Camera and Library.
- Search pill and translucent four-icon dock (Phone, Messages, Contacts, Settings).
- Four selectable wallpapers and persisted notification/wallpaper preferences.
- Custom visual styling for account, contacts, messages, settings and profile pages.
- Coordinates scale with the Minecraft GUI size; input hit-testing is scaled with the rendered phone.

## Backend

Default backend: `https://czsksubsubtierlist.wispbyte.app`

The mod calls the MinePhone REST API under `/minephone` and opens the WebSocket at `/minephone/ws`. Change the backend URL in Settings.

## Feature status

- MinePhone ID register/login: implemented.
- Friend search/requests/contacts: implemented.
- Direct messages and stored message history: implemented.
- Live WebSocket status/call signalling: implemented.
- Actual voice/video media transport in Minecraft: **not implemented yet**. FaceTime UI explicitly identifies this limitation and does not pretend a signal-only call has audio.
- Camera capture and media library integration: placeholders.
- Microsoft/Minecraft account verification: not implemented; MinePhone ID is a separate account.

## Build

Requires Java 21 and Gradle. From the project root run:

```bash
gradle build
```

The mod JAR is created in `build/libs/`. GitHub Actions builds the project and uploads an artifact named `MinePhone-0.3.3-JAR`.

## Install

Put the remapped mod JAR into `.minecraft/mods` on a Fabric 1.21.11 client with Fabric API installed. This is a client mod; the MinePhone backend is hosted separately.
