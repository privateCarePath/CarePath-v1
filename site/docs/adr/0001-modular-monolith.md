# ADR 0001: Modular monolith on Spring Boot + PostgreSQL

Status: accepted

## Context
One developer, Egyptian private hospitals as first customers, 24 screens across 8 departments, and a
need to ship M0–M2 quickly while staying able to scale.

## Decision
One Spring Boot application, one PostgreSQL database, packages per module (`identity`, `audit`, `adt`,
later `orders`, `nursing`, `billing`). Modules talk through services, never through each other's
repositories. The app is stateless (JWT + DB-backed refresh tokens), so it scales horizontally behind a
load balancer. Shared state that must be per-cluster (rate limits, permission cache) moves to Redis
when a second instance is added.

## Consequences
Simple deploys and transactions now; a module can be split out later if one part (for example
reporting) needs its own scaling. Module boundaries must be kept by review.
