# implements: RGW-WEB-03
# Build stage: the same Node as .nvmrc and CI.
FROM mirror.gcr.io/library/node:26.14.0-alpine@sha256:454d0b047f8c94058fee4e5c4c05c6ff84eb61989321c334cbb6f343f295a9eb AS build
WORKDIR /web
COPY package.json package-lock.json ./
RUN npm ci --ignore-scripts
COPY . .
RUN npm run build

# Serve stage: unprivileged nginx (user 101, port 8080), static files only.
FROM mirror.gcr.io/nginxinc/nginx-unprivileged:1.30.6-alpine@sha256:f5116ed4606f3eb015dd4a8e28cb9b351476dc0ad4bc6e9f93b19cec130cdf03
ENV NGINX_ENVSUBST_FILTER=^COMPLY_
COPY nginx/default.conf.template nginx/security-headers.inc.template /etc/nginx/templates/
COPY --chmod=0755 nginx/05-comply-config.sh /docker-entrypoint.d/05-comply-config.sh
COPY --from=build /web/dist/web/browser /usr/share/nginx/html
EXPOSE 8080
