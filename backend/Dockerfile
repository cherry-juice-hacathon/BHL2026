FROM node:22-bookworm-slim AS build
# Settlement tests generate X.509 fixtures using the OpenSSL CLI.
RUN apt-get update \
    && apt-get install -y --no-install-recommends openssl \
    && rm -rf /var/lib/apt/lists/*
WORKDIR /app/backend
COPY backend/package*.json ./
RUN npm install --no-audit --no-fund
COPY backend/ .
COPY tests/protocol-vectors.json /app/tests/protocol-vectors.json
RUN npm run build && npm test && npm prune --omit=dev --no-audit --no-fund

FROM node:22-bookworm-slim AS runtime
ENV NODE_ENV=production PORT=3000 OTC_DB=/data/ledger.sqlite
WORKDIR /app
COPY --from=build --chown=node:node /app/backend/node_modules ./node_modules
COPY --from=build --chown=node:node /app/backend/dist ./dist
COPY --from=build --chown=node:node /app/backend/admin-web ./admin-web
COPY --from=build --chown=node:node /app/backend/package.json ./package.json
RUN mkdir -p /data && chown node:node /data
USER node
EXPOSE 3000
CMD ["node", "dist/main.js"]
