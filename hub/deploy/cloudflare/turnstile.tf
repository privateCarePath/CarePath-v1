# Widget for the public login/register/forgot-password forms. The backend verifies
# every token server-side with TURNSTILE_SECRET_KEY (phase A2, SiteverifyTurnstileVerifier).
resource "cloudflare_turnstile_widget" "auth_forms" {
  account_id = var.account_id
  name       = "CarePath auth forms"
  domains    = length(var.frontend_hostnames) > 0 ? var.frontend_hostnames : [var.domain]
  mode       = "managed"
}
