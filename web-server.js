'use strict';

const express = require('express');
const fs = require('node:fs');
const path = require('node:path');
const http = require('node:http');
const { attachMinePhone } = require('./backend/src/server');

const app = express();
const server = http.createServer(app);

const PORT = Number(process.env.WEB_PORT || process.env.PORT || 14779);
const RESULTS_FILE = path.join(__dirname, 'match-results.json');
const PUBLIC_DIR = path.join(__dirname, 'public');

const PUBLIC_GUILD_ID =
    process.env.PUBLIC_GUILD_ID || '1574853529074540714';

const DISCORD_TOKEN = process.env.DISCORD_TOKEN || '';

const userCache = new Map();

// ==============================
// KIT NAME NORMALIZATION
// ==============================

function normalizeKit(kit) {
    const name = String(kit || '')
        .trim()
        .toLowerCase()
        .replace(/[\s_-]/g, '');

    const aliases = {
        'dort': 'Dort',
        'hypermace': 'Hyper-Mace',
        'bowpot': 'Bow-Pot',
        'shieldless': 'Shieldless',
        'spearely': 'Ely-Spear',
        'elyspear': 'Ely-Spear',
        'lifesteal': 'Lifesteal'
    };

    return aliases[name] || String(kit || '').trim();
}

// ==============================
// READ DATA
// ==============================

function readResults() {
    try {
        const data = JSON.parse(
            fs.readFileSync(RESULTS_FILE, 'utf8')
        );

        return Array.isArray(data) ? data : [];
    } catch (error) {
        if (error.code !== 'ENOENT') {
            console.error('[WEB API] Read error:', error);
        }

        return [];
    }
}

// ==============================
// NORMALIZE DATA
// ==============================

function publicResults() {
    let rows = readResults();

    if (PUBLIC_GUILD_ID) {
        rows = rows.filter(
            row => String(row.guildId) === String(PUBLIC_GUILD_ID)
        );
    }

    return rows.map(row => ({
        userId: String(row.userId || ''),
        mcNick: String(row.mcNick || ''),
        gamemode: normalizeKit(row.kit),
        kit: normalizeKit(row.kit),

        tier: row.newTier == null
            ? null
            : String(row.newTier).trim(),

        outcome: row.newTier == null
            ? null
            : String(row.newTier).trim(),

        oldTier: row.oldTier == null
            ? null
            : String(row.oldTier).trim(),

        createdAt: row.createdAt || null,
        testerId: String(row.testerId || ''),
        note: row.note || null,
        retired: !!row.retired
    })).filter(row => row.userId);
}

// ==============================
// DISCORD USER
// ==============================

async function discordUser(id) {
    if (userCache.has(id)) {
        return userCache.get(id);
    }

    let name = null;

    if (DISCORD_TOKEN) {
        try {
            const response = await fetch(
                `https://discord.com/api/v10/users/${id}`,
                {
                    headers: {
                        Authorization: `Bot ${DISCORD_TOKEN}`
                    }
                }
            );

            if (response.ok) {
                const user = await response.json();
                name = user.global_name || user.username || null;
            }
        } catch (error) {
            console.error(
                '[WEB API] Discord user error:',
                error.message
            );
        }
    }

    userCache.set(id, name);
    return name;
}

// ==============================
// STATIC WEBSITE
// ==============================

app.use(express.static(PUBLIC_DIR));

app.get('/', (req, res) => {
    const indexPath = path.join(PUBLIC_DIR, 'index.html');

    if (!fs.existsSync(indexPath)) {
        return res.status(500).send(
            'CZSKTIERS ERROR: public/index.html not found'
        );
    }

    res.sendFile(indexPath);
});

// ==============================
// CZSKTIERS HEALTH
// ==============================

app.get('/api/health', (req, res) => {
    res.json({
        ok: true,
        service: 'CZSKTIERS API',
        guildId: PUBLIC_GUILD_ID
    });
});

// ==============================
// ALL RESULTS
// ==============================

app.get('/api/results', (req, res) => {
    res.setHeader('Cache-Control', 'no-store');
    res.json(publicResults());
});

// ==============================
// PLAYERS
// ==============================

app.get('/api/players', async (req, res) => {
    try {
        res.setHeader('Cache-Control', 'no-store');

        const rows = publicResults();

        const ids = [...new Set(
            rows.map(row => row.userId)
        )];

        const names = await Promise.all(
            ids.map(id => discordUser(id))
        );

        const nameMap = {};

        ids.forEach((id, index) => {
            nameMap[id] = names[index];
        });

        const result = rows.map(row => ({
            ...row,
            displayName: nameMap[row.userId] || null,
            minecraftName: row.mcNick || null
        }));

        res.json(result);

    } catch (error) {
        console.error('[WEB API] Players error:', error);

        res.status(500).json({
            error: 'Failed to load players'
        });
    }
});

// ==============================
// SINGLE PLAYER
// ==============================

app.get('/api/player/:id', async (req, res) => {
    try {
        res.setHeader('Cache-Control', 'no-store');

        const id = String(req.params.id);

        const rows = publicResults().filter(
            row => row.userId === id
        );

        if (!rows.length) {
            return res.status(404).json({
                error: 'Player not found'
            });
        }

        res.json({
            userId: id,
            displayName: await discordUser(id),
            mcNick: rows.at(-1)?.mcNick || null,
            minecraftName: rows.at(-1)?.mcNick || null,
            results: rows
        });

    } catch (error) {
        console.error('[WEB API] Player error:', error);

        res.status(500).json({
            error: 'Failed to load player'
        });
    }
});

// ==============================
// MINEPHONE API + WEBSOCKET
// Mounted on the same Express app and HTTP port as CZSKTIERS.
// Client URLs: /minephone/api/... and /minephone/ws
// ==============================

const minephoneReady = attachMinePhone({
    app,
    server,
    basePath: '/minephone'
});

// ==============================
// 404
// ==============================

app.use((req, res) => {
    res.status(404).send('404 - Not found');
});

// ==============================
// START
// ==============================

minephoneReady.then(() => {
    server.listen(PORT, '0.0.0.0', () => {
        console.log(
            '[CZSKTIERS WEB] Website/API listening on port ' + PORT
        );

        console.log(
            '[CZSKTIERS WEB] Public guild: ' + PUBLIC_GUILD_ID
        );

        console.log(
            '[CZSKTIERS WEB] Public folder: ' + PUBLIC_DIR
        );

        console.log(
            '[CZSKTIERS WEB] index.html exists: ' +
            fs.existsSync(path.join(PUBLIC_DIR, 'index.html'))
        );

        console.log(
            '[CZSKTIERS WEB] Results loaded: ' +
            publicResults().length
        );
        console.log('[MINEPHONE] Ready at /minephone');
    });
}).catch(error => {
    console.error('[MINEPHONE] Failed to initialize; web server was not started:', error);
    process.exitCode = 1;
});
