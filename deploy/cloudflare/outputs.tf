output "name_servers" {
  description = "Set these as the domain's nameservers at your registrar."
  value       = cloudflare_zone.main.name_servers
}

output "api_hostname" {
  value = local.api_host
}

output "tunnel_token" {
  description = "Value for TUNNEL_TOKEN in the cloudflared container."
  value       = data.cloudflare_zero_trust_tunnel_cloudflared_token.carepath.token
  sensitive   = true
}

output "turnstile_site_key" {
  description = "Public site key for the frontend."
  value       = cloudflare_turnstile_widget.auth_forms.sitekey
}

output "turnstile_secret_key" {
  description = "Value for TURNSTILE_SECRET_KEY on the backend."
  value       = cloudflare_turnstile_widget.auth_forms.secret
  sensitive   = true
}
