FROM node:25-alpine AS deps
WORKDIR /app
COPY package.json package-lock.json ./
RUN npm ci

FROM node:25-alpine AS build
WORKDIR /app
ENV NEXT_TELEMETRY_DISABLED=1
COPY --from=deps /app/node_modules ./node_modules
COPY . .
RUN npm run build

FROM node:25-alpine
WORKDIR /app
ENV NODE_ENV=production NEXT_TELEMETRY_DISABLED=1 HOSTNAME=0.0.0.0 PORT=3000
# Muda todo dia (build-arg do workflow): sem isso o cache do GitHub reaproveita a camada antiga do
# "apk upgrade" enquanto a imagem base não muda, e as correções do Alpine nunca entram.
ARG APK_UPGRADE_DATE
# Em produção só roda "node": tira npm/npx/corepack/yarn da imagem base (as CVEs que o Trivy acha estão neles)
RUN apk upgrade --no-cache && rm -rf /usr/local/lib/node_modules /usr/local/bin/npm /usr/local/bin/npx /usr/local/bin/corepack \
           /usr/local/bin/yarn /usr/local/bin/yarnpkg /opt/yarn-*
COPY --from=build --chown=node:node /app/.next/standalone ./
COPY --from=build --chown=node:node /app/.next/static ./.next/static
# O "standalone" do Next não leva a pasta public/ (logo, ícones, sw.js do PWA): copia à parte
COPY --from=build --chown=node:node /app/public ./public
USER node
EXPOSE 3000
CMD ["node", "server.js"]
