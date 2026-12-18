FROM node:22-alpine AS build
WORKDIR /app
COPY package.json package-lock.json ./
RUN npm ci
COPY tsconfig.json ./
COPY src ./src
RUN npm run build && npm prune --omit=dev

FROM node:22-alpine
WORKDIR /app
ENV NODE_ENV=production
# Muda todo dia (build-arg do workflow): sem isso o cache do GitHub reaproveita a camada antiga do
# "apk upgrade" enquanto a imagem base não muda, e as correções do Alpine nunca entram.
ARG APK_UPGRADE_DATE
# Em produção só roda "node": tira npm/npx/corepack/yarn da imagem base (as CVEs que o Trivy acha estão neles)
RUN apk upgrade --no-cache && rm -rf /usr/local/lib/node_modules /usr/local/bin/npm /usr/local/bin/npx /usr/local/bin/corepack \
           /usr/local/bin/yarn /usr/local/bin/yarnpkg /opt/yarn-*
COPY --from=build --chown=node:node /app/node_modules ./node_modules
COPY --from=build --chown=node:node /app/dist ./dist
COPY --chown=node:node package.json ./
RUN mkdir -p /home/node/.claude && chown node:node /home/node/.claude
USER node
EXPOSE 3001
CMD ["node", "dist/server.js"]
