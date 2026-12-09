#!/usr/bin/env sh
set -eu
cd "$(dirname "$0")"
if [ ! -d node_modules ]; then npm install; fi
if [ -z "${MINEPHONE_TOKEN_SECRET:-}" ]; then
  export MINEPHONE_TOKEN_SECRET="$(node -e "process.stdout.write(require('node:crypto').randomBytes(48).toString('hex'))")"
fi
export PORT="${PORT:-8080}"
echo "Starting MinePhone backend on port ${PORT}"
npm start
