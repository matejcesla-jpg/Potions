# Duhrt + MinePhone: one Wispbyte Node.js process

This update mounts the MinePhone REST API and WebSocket endpoint inside Duhrt's existing Express server. It does **not** create a second listener or change the Discord bot's `index.js` startup line (`require('./web-server')`).

## Files in this patch

Copy these files into the root of the Duhrt project, preserving the folders:

- `package.json` — same Duhrt dependencies plus the required direct dependency `ws`.
- `web-server.js` — preserves the CZSKTIERS routes, shares its HTTP server, and mounts MinePhone at `/minephone`.
- `backend/src/server.js` — MinePhone account/friend/chat/WebSocket backend adapted as an attachable module.

The Minecraft client networking patch is supplied separately as `MinePhone-Client-Path-Patch-0.3.1.zip`. Do not copy its `src/` folder into the Duhrt Node.js project.

Do not replace Duhrt's `index.js`, `.env`, queue files, `match-results.json`, or `public/` directory.

## 1. Back up first

Before uploading, download a backup of the current Duhrt files, especially `web-server.js`, `package.json`, and the entire data folder.

## 2. Upload the patch

Upload/replace the three server files listed above. Keep the existing root `index.js`; it already does `require('./web-server')`.

## 3. Add the dependency

The root `package.json` adds `ws`. In the Wispbyte console/terminal, run:

```bash
npm install
```

Keep the existing startup command that starts Duhrt's `index.js`.

## 4. Secret key and data storage

You do not need to generate or enter a secret manually. On first startup, MinePhone automatically creates a random 48-byte signing secret at `./data/.minephone-secret` and reuses it on later restarts. The account/message database is stored separately at `./data/minephone.json`. Both files stay separate from Duhrt's existing JSON data.

Keep the `data/` directory between restarts and do not delete `.minephone-secret`. If that file is lost or replaced, all existing MinePhone login sessions will become invalid and users will need to sign in again. Optionally, you may set `MINEPHONE_TOKEN_SECRET` (at least 32 characters) or `MINEPHONE_SECRET_FILE` in Wispbyte environment settings, but this is not required for normal setup.

## 5. Endpoints

The existing host/port is reused:

- Health: `https://YOUR-WISPBYTE-DOMAIN/minephone/health`
- Register: `POST /minephone/api/register`
- Login: `POST /minephone/api/login`
- Friends/messages: `/minephone/api/...`
- WebSocket: `wss://YOUR-WISPBYTE-DOMAIN/minephone/ws`

The CZSKTIERS endpoints remain at their original paths (`/api/health`, `/api/results`, etc.).

## 6. Update the Minecraft mod

Separately extract `MinePhone-Client-Path-Patch-0.3.1.zip` into the MinePhone Fabric mod project, replacing `src/client/java/dev/minephone/client/network/MinePhoneService.java`, then rebuild the mod JAR. In MinePhone Settings, enter only the base Wispbyte URL, for example `https://your-server.wispbyte.app` — do **not** append `/minephone` because the mod adds that path itself.

## Audio note

MinePhone 0.3.0 uses Java Sound directly for the microphone and speakers and relays audio through its authenticated MinePhone WebSocket. Simple Voice Chat is therefore not required for MinePhone's own voice calls. This is separate from Discord voice in Duhrt. The current relay is a functional alpha, not end-to-end encrypted; use HTTPS/WSS and test with trusted accounts only.

## Safe rollout

1. Back up current files.
2. Upload the patch and run `npm install`.
3. No manual secret setup is required; the backend creates its persistent secret on first startup.
4. Restart once and confirm the startup log includes `[MINEPHONE] Ready at /minephone`.
5. Open `/minephone/health` and confirm JSON says `service: \"minephone\"`.
6. Confirm the original site `/api/health` and Discord bot commands still work.
7. Only then change the MinePhone backend URL in Minecraft and create test accounts.

If startup fails, restore the backed-up `web-server.js` and `package.json`; the patch does not change Duhrt's `index.js` or Discord bot source.
