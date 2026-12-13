-- Identity, tenancy and audit. Every hospital-owned table carries hospital_id.
create table hospitals (
    id          uuid primary key,
    name        varchar(200) not null,
    created_at  timestamptz  not null default now()
);

create table departments (
    code     varchar(32)  primary key,
    name_ar  varchar(100) not null
);

create table app_users (
    id               uuid primary key,
    hospital_id      uuid         not null references hospitals (id),
    username         varchar(64)  not null unique,
    full_name        varchar(200) not null,
    password_hash    varchar(100),
    status           varchar(16)  not null check (status in ('ACTIVE', 'SUSPENDED')),
    failed_attempts  int          not null default 0,
    locked_until     timestamptz,
    last_login_at    timestamptz,
    created_at       timestamptz  not null default now(),
    version          bigint       not null default 0
);
create index ix_app_users_hospital on app_users (hospital_id);

create table user_departments (
    user_id          uuid        not null references app_users (id) on delete cascade,
    department_code  varchar(32) not null references departments (code),
    primary key (user_id, department_code)
);

create table default_permissions (
    department_code  varchar(32) not null references departments (code),
    screen           varchar(32) not null,
    action           varchar(16) not null check (action in ('VIEW', 'EDIT', 'APPROVE')),
    primary key (department_code, screen, action)
);

create table department_permissions (
    hospital_id      uuid        not null references hospitals (id),
    department_code  varchar(32) not null references departments (code),
    screen           varchar(32) not null,
    action           varchar(16) not null check (action in ('VIEW', 'EDIT', 'APPROVE')),
    primary key (hospital_id, department_code, screen, action)
);

create table refresh_tokens (
    id               uuid primary key,
    user_id          uuid        not null references app_users (id) on delete cascade,
    family_id        uuid        not null,
    token_hash       varchar(64) not null unique,
    department_code  varchar(32) not null references departments (code),
    expires_at       timestamptz not null,
    revoked_at       timestamptz,
    created_at       timestamptz not null default now()
);
create index ix_refresh_tokens_family on refresh_tokens (family_id);
create index ix_refresh_tokens_user on refresh_tokens (user_id);

create table password_setup_tokens (
    id          uuid primary key,
    user_id     uuid        not null references app_users (id) on delete cascade,
    token_hash  varchar(64) not null unique,
    expires_at  timestamptz not null,
    used_at     timestamptz
);

create table audit_events (
    id           uuid primary key,
    hospital_id  uuid,
    user_id      uuid,
    action       varchar(64) not null,
    entity_type  varchar(64),
    entity_id    varchar(64),
    ip           varchar(64),
    at           timestamptz not null default now()
);
create index ix_audit_events_hospital_at on audit_events (hospital_id, at desc);
create index ix_audit_events_user on audit_events (user_id);
