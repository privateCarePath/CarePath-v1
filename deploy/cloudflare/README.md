# Cloudflare edge for CarePath

Terraform for everything Cloudflare puts in front of the Spring Boot API. Nothing
here is applied yet: CarePath has no domain and no deployment. Apply it once both exist.

| File | What it sets up |
|---|---|
| `zone.tf` | The zone; TLS Full (strict), Always HTTPS, TLS ≥ 1.2, HSTS, 0-RTT off; Bot Fight Mode |
| `tunnel.tf` | Cloudflare Tunnel to the app (no inbound ports), `api.<domain>` DNS, `/actuator` → 404 |
| `waf.tf` | Custom rules (block Actuator, odd methods, scanner probes like `/.env`, optional geo); auth rate limit; managed rulesets on paid plans |
| `turnstile.tf` | Turnstile widget for the public auth forms |
| `access.tf` | Zero Trust Access login in front of the platform console (`/platform` screens and `/api/v1/platform`), and optionally staging and admin hostnames |

## Plan limits this is written for

The defaults fit the **Free** plan: 1 rate-limit rule (10 s period, 10 s block),
5 custom rules, and the Free Managed Ruleset that Cloudflare applies on its own.
Set `plan = "pro"` (or higher) to add the full Cloudflare Managed Ruleset and the
OWASP Core Ruleset. OWASP starts in log mode; switch it to block after a week of
reviewing Security Events, because clinical free-text fields can trip it.

## Apply

1. Create an API token (My Profile → API Tokens) with: Zone Edit, Zone Settings
   Edit, DNS Edit, Zone WAF Edit, Bot Management Edit, Cloudflare Tunnel Edit,
   Turnstile Sites Edit, and Access: Apps and Policies Edit if you enable Access.
2. `cp terraform.tfvars.example terraform.tfvars` and fill it in.
3. Run:
   ```bash
   export CLOUDFLARE_API_TOKEN=...
   terraform init
   terraform apply
   ```
4. Set the `name_servers` output as the domain's nameservers at your registrar.
5. `terraform output -raw tunnel_token` → `TUNNEL_TOKEN` for cloudflared.
6. `terraform output -raw turnstile_site_key` → `VITE_TURNSTILE_SITE_KEY` for the
   frontend build, together with `TURNSTILE_ENABLED=true` on the backend (see
   `frontend/README.md`). `terraform output -raw turnstile_secret_key` →
   `TURNSTILE_SECRET_KEY` on the backend once A2's filter verifies tokens.

## The platform console behind Access

The platform admin's sign-in is the most privileged in the system, and it is served
on the same hostname as the clinic app. With `enable_access = true`, Cloudflare Access
sits in front of the platform screens (`/platform`, `/platform/login`,
`/platform/clinics/…`) and their API (`/api/v1/platform`) on the API host: only the
emails in `access_allowed_emails` get through, and clinic staff routes are untouched.
The API path is the one that protects data; covering the screens too keeps the
platform sign-in form itself out of sight. Leave it
off and the platform login is open to anyone who can reach the site, guarded only by
its password, the lockout and the rate limits.

The backend refuses any path with percent-encoding in it, so `/api/v1/%70latform/...`
cannot reach the platform routes around this rule.

A browser gets the Access login page the first time it opens `/platform`. From a terminal, sign in with `cloudflared` first:

```bash
cloudflared access login https://api.<domain>/api/v1/platform
cloudflared access curl https://api.<domain>/api/v1/platform/facilities -H "Authorization: Bearer <platform token>"
```

State contains the tunnel token and the Turnstile secret: use an encrypted remote
backend (see `versions.tf`) and never commit `*.tfstate`.

## Running the app behind the tunnel

The app publishes **no port**; only cloudflared talks to it:

```yaml
services:
  carepath-backend:
    # image: ...
    environment:
      CLOUDFLARE_ENABLED: "true"
      # cloudflared is the only peer. Trust CF-Connecting-IP from its fixed address
      # only, so per-IP rate limits key on the real visitor.
      CLOUDFLARE_IP_RANGES: "172.30.0.10/32"
      # The same address for X-Forwarded-*, as a regular expression. The app does
      # not start without it.
      SERVER_TOMCAT_REMOTEIP_INTERNAL_PROXIES: "172\\.30\\.0\\.10"
    networks: [edge]
    # no "ports:" — the API must not be reachable except through the tunnel

  cloudflared:
    image: cloudflare/cloudflared:2026.11.0
    command: tunnel --no-autoupdate run
    environment:
      TUNNEL_TOKEN: ${TUNNEL_TOKEN}
    networks:
      edge:
        ipv4_address: 172.30.0.10
    restart: unless-stopped

networks:
  edge:
    ipam:
      config:
        - subnet: 172.30.0.0/24
```

Why `CLOUDFLARE_IP_RANGES` changes: with a tunnel, requests reach Tomcat from
cloudflared, not from Cloudflare's public edge ranges. With the built-in list,
`ClientAddressResolver` would ignore `CF-Connecting-IP`, and every visitor would
share cloudflared's rate-limit bucket.

**Check before go-live:** with `SERVER_TOMCAT_REMOTEIP_INTERNAL_PROXIES` set,
`X-Forwarded-For` is believed only from cloudflared. Confirm on staging that the
address the rate limiter logs is the real visitor IP. Then confirm that a
spoofed `X-Forwarded-For` or `CF-Connecting-IP` sent by the client doesn't change it.

## Patient data (PHI)

Proxying, WAF, Tunnel and Access do not store request bodies, but Cloudflare still
processes PHI in transit. For HIPAA, sign a BAA with Cloudflare (Enterprise) before
real patient data flows. Do not turn on Logpush with request bodies or headers,
and do not put PHI in R2 without a BAA.

## What stays in the app

Cloudflare is an outer layer. The app keeps its own JWT auth, deny-by-default
authorization, tenant isolation, Redis rate limits, input validation and Turnstile
Siteverify. The edge rules are no substitute for any of them.

## Local development

A dev Turnstile widget, "CarePath dev (localhost)", exists for `localhost` and
`127.0.0.1`. Site key: `0x4AAAAAAGYqI8rAFJja1YXG` (public). Its secret key is in the
dashboard (Turnstile → the widget → Settings); put it in your local env as
`TURNSTILE_SECRET_KEY`, never in a committed file. Automated tests should use
Cloudflare's documented test keys instead, so they never call the real Siteverify.
