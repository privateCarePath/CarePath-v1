-- M5: versioned price lists, contracts with coverage / discount / cap / exclusions, payer-patient split, claims.

create table price_lists (
    id           uuid primary key,
    hospital_id  uuid         not null references hospitals (id),
    name         varchar(100) not null,
    is_cash      boolean      not null default false,
    active       boolean      not null default true,
    created_at   timestamptz  not null default now(),
    unique (hospital_id, name)
);
create unique index ux_price_lists_cash on price_lists (hospital_id) where is_cash;

create table price_list_versions (
    id             uuid primary key,
    hospital_id    uuid         not null references hospitals (id),
    price_list_id  uuid         not null references price_lists (id),
    version_no     int          not null,
    valid_from     timestamptz  not null,
    status         varchar(10)  not null check (status in ('PENDING', 'ACTIVE', 'REJECTED')),
    note           varchar(300),
    created_by     uuid         references app_users (id),
    created_at     timestamptz  not null default now(),
    decided_by     uuid         references app_users (id),
    decided_at     timestamptz,
    version        bigint       not null default 0,
    unique (price_list_id, version_no)
);
create index ix_price_versions_active on price_list_versions (price_list_id, valid_from desc) where status = 'ACTIVE';

create table price_list_lines (
    version_id  uuid           not null references price_list_versions (id),
    item_type   varchar(10)    not null check (item_type in ('SERVICE', 'BED')),
    item_key    varchar(32)    not null,
    price       numeric(12, 2) not null check (price >= 0),
    primary key (version_id, item_type, item_key)
);

create table contracts (
    id                 uuid primary key,
    hospital_id        uuid           not null references hospitals (id),
    name               varchar(150)   not null,
    payer_kind         varchar(12)    not null check (payer_kind in ('INSURER', 'COMPANY', 'SYNDICATE', 'OTHER')),
    price_list_id      uuid           not null references price_lists (id),
    coverage_percent   numeric(5, 2)  not null check (coverage_percent between 0 and 100),
    discount_percent   numeric(5, 2)  not null check (discount_percent between 0 and 100),
    max_per_admission  numeric(12, 2) check (max_per_admission > 0),
    valid_from         date           not null,
    valid_to           date,
    active             boolean        not null default true,
    note               varchar(500),
    version            bigint         not null default 0,
    unique (hospital_id, name),
    check (valid_to is null or valid_to >= valid_from)
);

create table contract_exclusions (
    contract_id  uuid        not null references contracts (id),
    item_type    varchar(10) not null check (item_type in ('SERVICE', 'BED')),
    item_key     varchar(32) not null,
    primary key (contract_id, item_type, item_key)
);

alter table admissions add column contract_id uuid references contracts (id);
create index ix_admissions_contract on admissions (contract_id) where contract_id is not null;

-- Every charge line records what it is and how it was split.
alter table account_charges
    add column item_type varchar(10),
    add column item_key varchar(32),
    add column contract_discount numeric(12, 2) not null default 0,
    add column payer_amount numeric(12, 2) not null default 0,
    add column patient_amount numeric(12, 2);
update account_charges set patient_amount = amount;
alter table account_charges alter column patient_amount set not null;
alter table account_charges add constraint ck_account_charges_split check (contract_discount + payer_amount + patient_amount = amount);

create table contract_claims (
    id              uuid primary key,
    hospital_id     uuid           not null references hospitals (id),
    contract_id     uuid           not null references contracts (id),
    admission_id    uuid           not null unique references admissions (id),
    amount          numeric(12, 2) not null check (amount > 0),
    status          varchar(8)     not null check (status in ('OPEN', 'SETTLED')),
    created_at      timestamptz    not null default now(),
    settled_amount  numeric(12, 2) check (settled_amount >= 0),
    settled_at      timestamptz,
    settled_by      uuid           references app_users (id),
    reference       varchar(100),
    version         bigint         not null default 0
);
create index ix_contract_claims_hospital on contract_claims (hospital_id, created_at desc);

-- Each existing hospital gets its cash list, version 1, from the M4 prices.
insert into price_lists (id, hospital_id, name, is_cash) select gen_random_uuid(), h.id, 'قائمة أسعار النقدي', true from hospitals h;
insert into price_list_versions (id, hospital_id, price_list_id, version_no, valid_from, status, note, decided_at)
select gen_random_uuid(), l.hospital_id, l.id, 1, timestamptz '1970-01-01 00:00:00+00', 'ACTIVE', 'الأسعار الأولية', now() from price_lists l;
insert into price_list_lines (version_id, item_type, item_key, price)
select v.id, 'SERVICE', s.code, s.price from price_list_versions v join services s on s.hospital_id = v.hospital_id;
insert into price_list_lines (version_id, item_type, item_key, price)
select v.id, 'BED', r.bed_class, r.daily_rate from price_list_versions v join bed_class_rates r on r.hospital_id = v.hospital_id;
