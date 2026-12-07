FROM node:22-alpine AS build
WORKDIR /src

# Lockfile first so source-only changes can reuse the dependency layer.
COPY package.json package-lock.json ./
RUN npm ci
COPY . ./
RUN npm test && npm run build

# docker build --target artifacts --output type=local,dest=./output .
# writes the static site into ./output/dist for a native Linux deployment.
FROM scratch AS artifacts
COPY --from=build /src/dist /dist

FROM nginx:stable-alpine AS runtime
ENV EASYIOT_API_UPSTREAM=easyiot:8080 \
    EASYIOT_WEB_ROOT=/usr/share/nginx/html \
    NGINX_ENVSUBST_FILTER="^(EASYIOT_API_UPSTREAM|EASYIOT_WEB_ROOT)$"

COPY --from=build /src/dist /usr/share/nginx/html
COPY nginx/default.conf.template /etc/nginx/templates/default.conf.template
EXPOSE 80
