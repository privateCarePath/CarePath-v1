-- M4: prices (placeholders until M5 price lists), patient account, payments, discounts, discharge.

alter table default_services add column price numeric(12, 2) not null default 0;
alter table services add column price numeric(12, 2) not null default 0 check (price >= 0);

-- Placeholder cash prices in EGP. Each hospital replaces them (price lists arrive in M5).
update default_services d set price = p.price from (values
    ('CBC', 150), ('RBS', 40), ('FBS', 40), ('HBA1C', 250), ('KFT', 200), ('LFT', 250), ('ELECT', 180), ('CRP', 150),
    ('PTINR', 150), ('URINE', 60), ('TROP', 400), ('CXR', 250), ('US_ABD', 400), ('CT_BRAIN', 1200), ('CT_ABD', 2000),
    ('ECG', 150), ('ECHO', 800)) as p(code, price)
where d.code = p.code;
update services s set price = d.price from default_services d where d.code = s.code;

create table default_bed_class_rates (
    bed_class   varchar(20)    primary key,
    daily_rate  numeric(12, 2) not null check (daily_rate >= 0)
);
insert into default_bed_class_rates (bed_class, daily_rate) values ('FIRST', 1500), ('SECOND', 800), ('ICU', 4000), ('SUITE', 3000);

create table bed_class_rates (
    hospital_id  uuid           not null references hospitals (id),
    bed_class    varchar(20)    not null,
    daily_rate   numeric(12, 2) not null check (daily_rate >= 0),
    primary key (hospital_id, bed_class)
);
insert into bed_class_rates (hospital_id, bed_class, daily_rate)
select h.id, d.bed_class, d.daily_rate from hospitals h cross join default_bed_class_rates d;

create table account_charges (
    id            uuid primary key,
    hospital_id   uuid           not null references hospitals (id),
    admission_id  uuid           not null references admissions (id),
    kind          varchar(8)     not null check (kind in ('BED_DAY', 'ORDER', 'MANUAL')),
    source_id     uuid,
    description   varchar(200)   not null,
    quantity      int            not null check (quantity between 1 and 1000),
    unit_price    numeric(12, 2) not null check (unit_price >= 0),
    amount        numeric(12, 2) not null check (amount >= 0),
    charged_at    timestamptz    not null default now(),
    charged_by    uuid           references app_users (id),
    voided_at     timestamptz,
    voided_by     uuid           references app_users (id),
    void_reason   varchar(300),
    version       bigint         not null default 0
);
create index ix_account_charges_admission on account_charges (admission_id);
-- An order is charged once.
create unique index ux_account_charges_source on account_charges (kind, source_id) where source_id is not null;

create table payments (
    id            uuid primary key,
    hospital_id   uuid           not null references hospitals (id),
    admission_id  uuid           not null references admissions (id),
    receipt_no    varchar(20)    not null,
    type          varchar(8)     not null check (type in ('DEPOSIT', 'PAYMENT', 'REFUND')),
    method        varchar(16)    not null check (method in ('CASH', 'CARD', 'INSTAPAY', 'WALLET', 'BANK_TRANSFER', 'CHEQUE')),
    amount        numeric(12, 2) not null check (amount > 0),
    reference     varchar(100),
    note          varchar(300),
    received_by   uuid           not null references app_users (id),
    received_at   timestamptz    not null default now(),
    request_key   varchar(64),
    voided_at     timestamptz,
    voided_by     uuid           references app_users (id),
    void_reason   varchar(300),
    version       bigint         not null default 0,
    unique (hospital_id, receipt_no),
    unique (hospital_id, request_key)
);
create index ix_payments_admission on payments (admission_id);
create index ix_payments_day on payments (hospital_id, received_at);

create table account_discounts (
    id            uuid primary key,
    hospital_id   uuid           not null references hospitals (id),
    admission_id  uuid           not null references admissions (id),
    kind          varchar(8)     not null check (kind in ('PERCENT', 'AMOUNT')),
    value         numeric(12, 2) not null check (value > 0),
    reason        varchar(300)   not null,
    status        varchar(8)     not null check (status in ('PENDING', 'APPROVED', 'REJECTED')),
    requested_by  uuid           not null references app_users (id),
    requested_at  timestamptz    not null default now(),
    decided_by    uuid           references app_users (id),
    decided_at    timestamptz,
    version       bigint         not null default 0,
    check (kind <> 'PERCENT' or value <= 100)
);
create index ix_account_discounts_admission on account_discounts (admission_id);
create index ix_account_discounts_pending on account_discounts (hospital_id, requested_at) where status = 'PENDING';

create table discharge_orders (
    id              uuid primary key,
    hospital_id     uuid          not null references hospitals (id),
    admission_id    uuid          not null unique references admissions (id),
    discharge_type  varchar(16)   not null check (discharge_type in ('HOME', 'TRANSFER_OUT', 'AGAINST_ADVICE', 'DECEASED')),
    summary         varchar(4000) not null,
    follow_up       varchar(1000),
    ordered_by      uuid          not null references app_users (id),
    ordered_at      timestamptz   not null,
    discharged_by   uuid          references app_users (id),
    discharged_at   timestamptz,
    version         bigint        not null default 0
);

-- Any EDIT or APPROVE grant includes VIEW: a department must be able to open the screen it works on.
-- The seed had two grants without it (reception: PAYMENTS.EDIT, NURSING_ENTRY.EDIT).
insert into default_permissions (department_code, screen, action)
select distinct department_code, screen, 'VIEW' from default_permissions where action <> 'VIEW'
on conflict do nothing;
insert into department_permissions (hospital_id, department_code, screen, action)
select distinct hospital_id, department_code, screen, 'VIEW' from department_permissions where action <> 'VIEW'
on conflict do nothing;
