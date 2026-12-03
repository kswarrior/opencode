FROM node:20.11-slim

WORKDIR /app

COPY package.json package-lock.json tsconfig.json ./
COPY src ./src
COPY tests ./tests
COPY config ./config
COPY skills ./skills
COPY public ./public
COPY .env.example ./

RUN npm ci \
    && npm run build \
    && npm prune --omit=dev

ENV NODE_ENV=production
ENV PORT=10000
EXPOSE 10000

CMD ["node", "dist/src/index.js"]
