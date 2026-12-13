# The origin opens no inbound port: cloudflared dials out to Cloudflare and the
# API is reachable only through the edge, so the WAF cannot be bypassed.
resource "cloudflare_zero_trust_tunnel_cloudflared" "carepath" {
  account_id = var.account_id
  name       = "carepath-api"
  config_src = "cloudflare"
}

resource "cloudflare_zero_trust_tunnel_cloudflared_config" "carepath" {
  account_id = var.account_id
  tunnel_id  = cloudflare_zero_trust_tunnel_cloudflared.carepath.id

  config = {
    ingress = [
      {
        # Actuator never leaves the private network, even if the WAF rule is removed.
        hostname = local.api_host
        path     = "^/actuator"
        service  = "http_status:404"
      },
      {
        hostname = local.api_host
        service  = var.origin_service
      },
      {
        service = "http_status:404"
      },
    ]
  }
}

resource "cloudflare_dns_record" "api" {
  zone_id = local.zone_id
  name    = local.api_host
  type    = "CNAME"
  content = "${cloudflare_zero_trust_tunnel_cloudflared.carepath.id}.cfargotunnel.com"
  proxied = true
  ttl     = 1
  comment = "CarePath API through Cloudflare Tunnel"
}

data "cloudflare_zero_trust_tunnel_cloudflared_token" "carepath" {
  account_id = var.account_id
  tunnel_id  = cloudflare_zero_trust_tunnel_cloudflared.carepath.id
}
