# CarePath web image: the built SPA behind nginx, which also proxies /api/ to the
# backend so the browser sees one origin. Build context: the repository root.
#   docker build -f deploy/server/web.Dockerfile -t carepath-web .
# Set VITE_TURNSTILE_SITE_KEY to turn Turnstile on (then set TURNSTILE_ENABLED=true
# and TURNSTILE_SECRET_KEY on the backend too: both sides or neither).

FROM node:22-alpine AS build
ARG VITE_TURNSTILE_SITE_KEY=""
ENV VITE_TURNSTILE_SITE_KEY=${VITE_TURNSTILE_SITE_KEY}
WORKDIR /build
COPY frontend/package.json frontend/package-lock.json ./
RUN npm ci --no-audit --no-fund
COPY frontend/ ./
# Same gates as CI: a live build, and no mock code in dist/.
RUN npm run build:live && npm run check:no-mock
# The shell CSP comes from src/shellCsp.ts through vite.config.ts, never retyped.
COPY deploy/server/nginx.conf.template /tmp/nginx.conf.template
RUN csp="$(node scripts/print-shell-csp.mjs)" \
 && case "$csp" in *'|'*) echo "unexpected | in CSP" >&2; exit 1;; esac \
 && sed "s|__SHELL_CSP__|${csp}|" /tmp/nginx.conf.template > /build/default.conf \
 && ! grep -q '__SHELL_CSP__' /build/default.conf

FROM nginxinc/nginx-unprivileged:1.31-alpine
COPY --from=build /build/default.conf /etc/nginx/conf.d/default.conf
COPY --from=build /build/dist /usr/share/nginx/html
# Security updates the base image doesn't have yet. After the pages, so that every new version of the app
# fetches them again instead of reusing an old layer.
USER root
RUN apk upgrade --no-cache
USER 101
EXPOSE 8080
