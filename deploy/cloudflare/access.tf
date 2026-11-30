# Cloudflare Access login in front of staging and admin frontends. Off by default:
# it needs Zero Trust enabled on the account (the free Zero Trust plan is enough
# for up to 50 users).
resource "cloudflare_zero_trust_access_policy" "team" {
  count      = var.enable_access ? 1 : 0
  account_id = var.account_id
  name       = "CarePath team"
  decision   = "allow"
  include    = [for e in var.access_allowed_emails : { email = { email = e } }]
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
