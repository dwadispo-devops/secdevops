FROM node:22-alpine AS build
WORKDIR /app
COPY package.json package-lock.json ./
RUN npm ci --no-audit --no-fund
COPY . .
RUN npm run build \
 && mkdir -p /site \
 && if [ -d dist/frontend/browser ]; then cp -r dist/frontend/browser/. /site/; else cp -r dist/*/browser/. /site/ 2>/dev/null || cp -r dist/*/. /site/; fi

FROM nginxinc/nginx-unprivileged:1.27-alpine
ENV SEC06_API_RATE=10r/s \
    SEC06_API_BURST=20 \
    SEC06_AUTH_RATE=10r/m \
    SEC06_AUTH_BURST=5 \
    SEC06_RETRY_AFTER=6 \
    SEC06_TRUSTED_PROXY=unix: \
    NGINX_ENVSUBST_FILTER=^SEC06_
COPY nginx.conf /etc/nginx/templates/default.conf.template
COPY --from=build /site /usr/share/nginx/html
EXPOSE 8080
HEALTHCHECK --interval=30s --timeout=5s --retries=3 CMD wget -qO- http://127.0.0.1:8080/ > /dev/null || exit 1
