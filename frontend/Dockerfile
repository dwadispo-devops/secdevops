FROM node:22-alpine AS build
WORKDIR /app
COPY package.json package-lock.json ./
RUN npm ci --no-audit --no-fund
COPY . .
RUN npm run build \
 && mkdir -p /site \
 && if [ -d dist/frontend/browser ]; then cp -r dist/frontend/browser/. /site/; else cp -r dist/*/browser/. /site/ 2>/dev/null || cp -r dist/*/. /site/; fi

FROM nginxinc/nginx-unprivileged:1.27-alpine
COPY nginx.conf /etc/nginx/conf.d/default.conf
COPY --from=build /site /usr/share/nginx/html
EXPOSE 8080
HEALTHCHECK --interval=30s --timeout=5s --retries=3 CMD wget -qO- http://127.0.0.1:8080/ > /dev/null || exit 1
