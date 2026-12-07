FROM node:22-alpine AS build
WORKDIR /workspace/app
COPY app/package*.json ./
RUN npm ci
COPY app/ ./
COPY front/src/video/player.ts ../front/src/video/player.ts
RUN npm test && npm run build
FROM nginx:stable-alpine
COPY app/nginx.conf /etc/nginx/conf.d/default.conf
COPY --from=build /workspace/app/dist /usr/share/nginx/html
