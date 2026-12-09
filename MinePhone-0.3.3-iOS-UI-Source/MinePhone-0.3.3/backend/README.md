# MinePhone backend

Small Node.js service for MinePhone account registration, contacts, presence and direct text messages.

## Run

```bash
npm install
node -e "console.log(require('node:crypto').randomBytes(48).toString('hex'))"
```

Set the generated secret, then start the server:

```bash
# Linux/macOS
export NODE_ENV=production
export MINEPHONE_TOKEN_SECRET='your-long-random-secret'
npm start
```

```powershell
# Windows PowerShell
$env:NODE_ENV = 'production'
$env:MINEPHONE_TOKEN_SECRET = 'your-long-random-secret'
npm start
```

`PORT` defaults to 8080 and `HOST` defaults to `0.0.0.0`. `MINEPHONE_DATA_FILE` defaults to `./data/minephone.json`. The parent directory is created automatically.

## Hosting

Deploy this directory as a Node.js service with `npm install` / `npm start`. Set `NODE_ENV=production`, `MINEPHONE_TOKEN_SECRET`, and `MINEPHONE_DATA_FILE` to a persistent-volume path. Put the app behind HTTPS/WSS. The backend must remain online for live presence and messaging. A local `127.0.0.1` address only works for the Minecraft player on that same computer.

## Data and security notes

- Passwords are stored as salted scrypt hashes; plaintext passwords are not stored.
- Session tokens are random and only their keyed hashes are persisted.
- Messages, user names, friend relationships and requests are stored in `minephone.json`.
- Message bodies are currently plaintext at rest and are not end-to-end encrypted.
- The backend does not verify Microsoft/Minecraft account ownership. MinePhone accounts are separate credentials. Never reuse a Microsoft password.
- Use a long secret, HTTPS/WSS, persistent private storage, backups and host access controls for a public deployment.
- This alpha includes a basic per-IP request limit and message length limits, but has not had a professional security audit.
