# MinePhone

Client-side Fabric mod project for Minecraft Java 1.21.11.

## Current milestone

- Press **P** to open or close the MinePhone screen.
- iPhone-inspired phone frame and app launcher.
- Placeholder pages for Messages, Contacts, FaceTime, Gallery, Settings and Profile.

## Requirements

- JDK 21
- Minecraft Java 1.21.11
- Fabric Loader
- Fabric API

## Build

Open this folder in IntelliJ IDEA or VS Code with Java and Gradle support, then run:

```powershell
gradle build
```

The distributable JAR will be in `build/libs/`.

For a standard Fabric workflow, you can also generate a fresh 1.21.11 project at https://fabricmc.net/develop/template/ and copy this project's `src` folder and Gradle configuration into it. This ensures you receive the current official Gradle wrapper files.

## Important

This is milestone 0.1.0: the client UI prototype only. It does not yet include accounts, networking, messages, voice calls, video calls, or a backend. Those will be added in later milestones.

IGN ownership must be verified through an official Microsoft/Minecraft account flow; a typed username alone is not proof of identity.
