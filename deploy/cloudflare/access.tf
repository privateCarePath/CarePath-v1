# Cloudflare Access login in front of the platform API (/api/v1/platform) and of any
# staging or admin hostnames. Off by default: it needs Zero Trust enabled on the
# account (the free Zero Trust plan is enough for up to 50 users). Turn it on before
# real use: without it the platform login is reachable by anyone.
resource "cloudflare_zero_trust_access_policy" "team" {
  count      = var.enable_access ? 1 : 0
  account_id = var.account_id
  name       = "CarePath team"
  decision   = "allow"
  include    = [for e in var.access_allowed_emails : { email = { email = e } }]
}

# The platform console's API: the most privileged sign-in in the system, served on
# the same hostname clinic staff use. Access on this one path keeps the platform
# login off the open internet while every staff route stays as it is. The backend
# refuses percent-encoded paths (SecurityConfig.httpFirewall), so a spelling such as
# /api/v1/%70latform cannot reach the platform routes around this rule.
resource "cloudflare_zero_trust_access_application" "platform_api" {
  count            = var.enable_access ? 1 : 0
  account_id       = var.account_id
  name             = "CarePath platform API"
  type             = "self_hosted"
  domain           = "${local.api_host}/api/v1/platform"
  destinations     = [{ type = "public", uri = "${local.api_host}/api/v1/platform" }]
  session_duration = "8h"
  policies = [{
    id         = cloudflare_zero_trust_access_policy.team[0].id
    precedence = 1
  }]
}

resource "cloudflare_zero_trust_access_application" "internal" {
  for_each         = var.enable_access ? toset(var.access_hostnames) : toset([])
  account_id       = var.account_id
  name             = "CarePath ${each.value}"
  type             = "self_hosted"
  domain           = each.value
  destinations     = [{ type = "public", uri = each.value }]
  session_duration = "8h"
  policies = [{
    id         = cloudflare_zero_trust_access_policy.team[0].id
    precedence = 1
  }]
}
