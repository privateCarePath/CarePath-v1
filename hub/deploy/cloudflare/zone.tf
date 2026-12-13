resource "cloudflare_zone" "main" {
  account = { id = var.account_id }
  name    = var.domain
  type    = "full"
}

locals {
  zone_id  = cloudflare_zone.main.id
  api_host = "${var.api_subdomain}.${var.domain}"

  # TLS and request-hygiene settings, available on every plan.
  zone_settings = {
    ssl                      = "strict" # Full (strict): the edge verifies the origin certificate
    always_use_https         = "on"
    automatic_https_rewrites = "on"
    min_tls_version          = "1.2"
    tls_1_3                  = "on"
    opportunistic_encryption = "on"
    browser_check            = "on"
    security_level           = "medium"
    "0rtt"                   = "off" # 0-RTT data can be replayed; the API takes POSTs
  }
}

resource "cloudflare_zone_setting" "settings" {
  for_each   = local.zone_settings
  zone_id    = local.zone_id
  setting_id = each.key
  value      = each.value
}

# HSTS at the edge. preload stays off until every subdomain is HTTPS-only for good:
# a preload listing is very slow to undo.
resource "cloudflare_zone_setting" "hsts" {
  zone_id    = local.zone_id
  setting_id = "security_header"
  value = {
    strict_transport_security = {
      enabled            = true
      max_age            = 31536000
      include_subdomains = true
      nosniff            = true
      preload            = false
    }
  }
}

resource "cloudflare_bot_management" "bots" {
  zone_id    = local.zone_id
  fight_mode = var.bot_fight_mode
}
