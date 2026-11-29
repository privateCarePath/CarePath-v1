locals {
  # Public, unauthenticated endpoints: the legacy list (docs/port/PORT-CHECKLIST.md)
  # plus the new frontend's B1/B3 flows (frontend/src/api). Each also gets Turnstile
  # and the app's Redis rate limit in phase A2.
  auth_paths = [
    "/api/v1/auth/login",
    "/api/v1/auth/recovery/request",
    "/api/v1/auth/recovery/verify",
    "/api/v1/auth/recovery/complete",
    "/api/v1/signup/start",
    "/api/v1/signup/verify",
    "/api/v1/portal/auth/register",
    "/api/v1/portal/auth/login",
    "/api/v1/portal/auth/forgot-password",
    "/api/v1/platform/auth/login",
  ]
  auth_paths_expr = join(" ", [for p in local.auth_paths : "\"${p}\""])
  on_api_host     = "http.host eq \"${local.api_host}\""

  geo_rule = length(var.allowed_countries) == 0 ? [] : [{
    description = "Block countries outside the allowed list"
    expression  = "(${local.on_api_host} and not ip.src.country in {${join(" ", [for c in var.allowed_countries : "\"${c}\""])}})"
    action      = "block"
    enabled     = true
  }]

  # The Free plan allows 5 custom rules; this list stays within that.
  custom_rules = concat([
    {
      description = "Block Actuator from the internet"
      expression  = "(starts_with(http.request.uri.path, \"/actuator\"))"
      action      = "block"
      enabled     = true
    },
    {
      description = "Block HTTP methods the API does not serve"
      expression  = "(${local.on_api_host} and not http.request.method in {\"GET\" \"HEAD\" \"POST\" \"PUT\" \"PATCH\" \"DELETE\" \"OPTIONS\"})"
      action      = "block"
      enabled     = true
    },
    {
      # The backend also serves the SPA shell and its client routes (/, /signup/...),
      # so only well-known probe targets are blocked, not every non-/api/ path.
      description = "Block scanner probes (/.env, /.git, WordPress, PHP)"
      expression  = "(starts_with(http.request.uri.path, \"/.env\") or starts_with(http.request.uri.path, \"/.git\") or starts_with(http.request.uri.path, \"/wp-\") or ends_with(http.request.uri.path, \".php\"))"
      action      = "block"
      enabled     = true
    },
  ], local.geo_rule)
}

resource "cloudflare_ruleset" "custom" {
  zone_id     = local.zone_id
  name        = "CarePath custom rules"
  description = "Edge filters in front of the CarePath API"
  kind        = "zone"
  phase       = "http_request_firewall_custom"
  rules       = local.custom_rules
}

resource "cloudflare_ruleset" "rate_limit" {
  zone_id     = local.zone_id
  name        = "CarePath rate limits"
  description = "Flood protection on public auth endpoints"
  kind        = "zone"
  phase       = "http_ratelimit"

  # One rule only: the Free plan allows exactly one.
  rules = [{
    description = "Auth endpoints: per-IP flood limit"
    expression  = "(${local.on_api_host} and http.request.method eq \"POST\" and http.request.uri.path in {${local.auth_paths_expr}})"
    action      = "block"
    action_parameters = {
      response = {
        status_code  = 429
        content_type = "application/json"
        content      = "{\"error\":\"rate_limited\"}"
      }
    }
    ratelimit = {
      characteristics     = ["ip.src", "cf.colo.id"]
      requests_per_period = var.auth_rate_limit.requests_per_period
      period              = var.auth_rate_limit.period
      mitigation_timeout  = var.auth_rate_limit.mitigation_timeout
    }
    enabled = true
  }]
}

# Free zones get the Cloudflare Free Managed Ruleset automatically. Paid plans add
# the full Cloudflare Managed Ruleset and the OWASP Core Ruleset (SQLi, XSS, ...).
resource "cloudflare_ruleset" "managed" {
  count       = var.plan == "free" ? 0 : 1
  zone_id     = local.zone_id
  name        = "CarePath managed rules"
  description = "Cloudflare Managed Ruleset and OWASP Core Ruleset"
  kind        = "zone"
  phase       = "http_request_firewall_managed"

  rules = [
    {
      description       = "Cloudflare Managed Ruleset"
      expression        = "true"
      action            = "execute"
      action_parameters = { id = "efb7b8c949ac4650a09736fc376e9aee" }
      enabled           = true
    },
    {
      # Start in log mode for a week, review Security Events for false positives on
      # clinical free-text fields, then switch the action to "block".
      description = "OWASP Core Ruleset"
      expression  = "true"
      action      = "execute"
      action_parameters = {
        id = "4814384a9e5d4991b9815dcfc25d2f1f"
        overrides = {
          action = "log"
        }
      }
      enabled = true
    },
  ]
}
