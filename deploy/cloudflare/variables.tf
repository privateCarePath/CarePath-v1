variable "account_id" {
  description = "Cloudflare account ID."
  type        = string
}

variable "domain" {
  description = "Apex domain CarePath runs under, for example carepath.example."
  type        = string
}

variable "plan" {
  description = "The zone's Cloudflare plan: free, pro, business or enterprise. Gates the managed rulesets and the rate-limit options."
  type        = string
  default     = "free"

  validation {
    condition     = contains(["free", "pro", "business", "enterprise"], var.plan)
    error_message = "plan must be free, pro, business or enterprise."
  }
}

variable "api_subdomain" {
  description = "Subdomain the backend API is served on (api => api.<domain>)."
  type        = string
  default     = "api"
}

variable "origin_service" {
  description = "Where cloudflared reaches the Spring Boot app, as seen from the cloudflared container."
  type        = string
  default     = "http://carepath-backend:8080"
}

variable "frontend_hostnames" {
  description = "Hostnames that render the Turnstile widget (the web frontend)."
  type        = list(string)
  default     = []
}

variable "allowed_countries" {
  description = "ISO country codes allowed to reach the API. Empty = no geo restriction."
  type        = list(string)
  default     = []
}

variable "auth_rate_limit" {
  description = <<-EOT
    Edge rate limit on the public auth endpoints, per client IP and data center.
    Free plan: period and mitigation_timeout must both be 10. The app keeps its own
    stricter Redis limits; this layer only absorbs floods before they reach the origin.
  EOT
  type = object({
    requests_per_period = number
    period              = number
    mitigation_timeout  = number
  })
  default = {
    requests_per_period = 10
    period              = 10
    mitigation_timeout  = 10
  }
}

variable "bot_fight_mode" {
  description = "Bot Fight Mode. On the Free plan it cannot be bypassed per path, so turn it off if a non-browser client (mobile app, integration) must call the API."
  type        = bool
  default     = true
}

variable "enable_access" {
  description = "Put Cloudflare Access in front of the platform API (/api/v1/platform on the API host) and the hostnames in access_hostnames. Requires Zero Trust to be enabled on the account."
  type        = bool
  default     = false
}

variable "access_hostnames" {
  description = "Hostnames to put behind Access login (staging, admin frontend)."
  type        = list(string)
  default     = []
}

variable "access_allowed_emails" {
  description = "Emails allowed through Access: the platform admins and anyone who needs the access_hostnames."
  type        = list(string)
  default     = []
}
