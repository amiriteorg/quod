# Quod API: one container, SQLite on the /data volume.
FROM oven/bun:1-alpine

WORKDIR /app

ARG VERSION=dev
ENV NODE_ENV=production \
    PORT=8787 \
    DATABASE_PATH=/data/quod.sqlite \
    VERSION=${VERSION}

# No runtime dependencies: package.json lists only dev tools (types, tsc), so there is
# nothing to `bun install --production`. Add that step back if a runtime dependency appears.
COPY package.json tsconfig.json ./
COPY src ./src

RUN mkdir -p /data && chown bun:bun /data
VOLUME ["/data"]

USER bun
EXPOSE 8787

HEALTHCHECK --interval=30s --timeout=3s --start-period=10s --retries=3 \
  CMD wget -q -O /dev/null "http://127.0.0.1:${PORT}/v1/health" || exit 1

CMD ["bun", "run", "src/index.ts"]
