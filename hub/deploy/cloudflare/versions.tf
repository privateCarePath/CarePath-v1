terraform {
  required_version = ">= 1.6"

  required_providers {
    cloudflare = {
      source = "cloudflare/cloudflare"
      # 5.29.0 (2026-11-11): newest release at least two weeks old.
      version = "5.29.0"
    }
  }

  # State holds the tunnel token and the Turnstile secret. Keep it in an
  # encrypted remote backend (for example R2 or S3 with encryption), never in git.
  # backend "s3" { ... }
}

# Reads the API token from the CLOUDFLARE_API_TOKEN environment variable.
provider "cloudflare" {}
