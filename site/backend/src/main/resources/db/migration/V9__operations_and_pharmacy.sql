-- M6: operating theatre and inpatient pharmacy.

-- Price lists, contract exclusions and the bill learn two new kinds of item.
alter table price_list_lines drop constraint price_list_lines_item_type_check;
alter table price_list_lines add constraint price_list_lines_item_type_check check (item_type in ('SERVICE', 'BED', 'SURGERY', 'DRUG'));
alter table contract_exclusions drop constraint contract_exclusions_item_type_check;
alter table contract_exclusions add constraint contract_exclusions_item_type_check check (item_type in ('SERVICE', 'BED', 'SURGERY', 'DRUG'));
alter table account_charges drop constraint account_charges_kind_check;
alter table account_charges add constraint account_charges_kind_check check (kind in ('BED_DAY', 'ORDER', 'MANUAL', 'SURGERY', 'DRUG'));

-- ---------- theatre ----------
create table operating_rooms (
    id           uuid primary key,
    hospital_id  uuid        not null references hospitals (id),
    name         varchar(60) not null,
    active       boolean     not null default true,
    sort_order   int         not null default 0,
    unique (hospital_id, name)
);

create table default_procedures (
    code             varchar(32) primary key,
    name_ar          varchar(150)   not null,
    default_minutes  int            not null check (default_minutes between 15 and 720),
    price            numeric(12, 2) not null check (price >= 0),
    sort_order       int            not null
);

create table procedures (
    id               uuid primary key,
    hospital_id      uuid           not null references hospitals (id),
    code             varchar(32)    not null,
    name_ar          varchar(150)   not null,
    default_minutes  int            not null check (default_minutes between 15 and 720),
    price            numeric(12, 2) not null check (price >= 0),
    active           boolean        not null default true,
    sort_order       int            not null default 0,
    unique (hospital_id, code)
);

create table surgeries (
    id                  uuid primary key,
    hospital_id         uuid         not null references hospitals (id),
    admission_id        uuid         not null references admissions (id),
    procedure_id        uuid         not null references procedures (id),
    room_id             uuid         not null references operating_rooms (id),
    surgeon             varchar(120) not null,
    anesthetist         varchar(120),
    starts_at           timestamptz  not null,
    ends_at             timestamptz  not null,
    status              varchar(12)  not null check (status in ('SCHEDULED', 'IN_PROGRESS', 'DONE', 'POSTPONED')),
    surgery_consent     boolean      not null default false,
    anesthesia_consent  boolean      not null default false,
    booked_by           uuid         not null references app_users (id),
    booked_at           timestamptz  not null default now(),
    started_at          timestamptz,
    finished_at         timestamptz,
    postponed_at        timestamptz,
    postponed_by        uuid         references app_users (id),
    postpone_reason     varchar(300),
    rescheduled_to      uuid         references surgeries (id),
    request_key         varchar(64),
    version             bigint       not null default 0,
    check (ends_at > starts_at),
    check (status <> 'POSTPONED' or postpone_reason is not null)
);
create index ix_surgeries_room_time on surgeries (room_id, starts_at);
create index ix_surgeries_hospital_time on surgeries (hospital_id, starts_at);
create index ix_surgeries_admission on surgeries (admission_id);
create unique index ux_surgeries_request on surgeries (hospital_id, request_key) where request_key is not null;
-- One operation running per room.
create unique index ux_surgeries_running on surgeries (room_id) where status = 'IN_PROGRESS';

create table surgery_reports (
    id              uuid primary key,
    hospital_id     uuid          not null references hospitals (id),
    surgery_id      uuid          not null references surgeries (id),
    version_no      int           not null,
    pre_diagnosis   varchar(300)  not null,
    post_diagnosis  varchar(300)  not null,
    steps           varchar(5000) not null,
    complications   varchar(2000),
    signed_by       uuid          not null references app_users (id),
    signed_at       timestamptz   not null default now(),
    unique (surgery_id, version_no)
);

-- Starting prices are placeholders for each hospital to replace in its price list.
insert into default_procedures (code, name_ar, default_minutes, price, sort_order) values
    ('LAP_CHOLE',  'استئصال المرارة بالمنظار', 90,  15000, 10),
    ('APPENDIX',   'استئصال الزايدة',          60,  8000,  20),
    ('HERNIA',     'فتق إربي',                 60,  9000,  30),
    ('KNEE_SCOPE', 'منظار ركبة',               60,  12000, 40),
    ('TKR',        'تغيير مفصل ركبة',          120, 45000, 50),
    ('THR',        'تغيير مفصل فخذ',           150, 50000, 60),
    ('TONSIL',     'استئصال اللوز',            45,  6000,  70),
    ('CSECTION',   'ولادة قيصرية',             60,  12000, 80);

-- ---------- pharmacy ----------
create table default_drugs (
    code           varchar(32) primary key,
    name           varchar(150)   not null,
    form           varchar(40)    not null,
    strength       varchar(40)    not null,
    price          numeric(12, 2) not null check (price >= 0),
    reorder_level  int            not null check (reorder_level >= 0),
    sort_order     int            not null
);

create table drugs (
    id             uuid primary key,
    hospital_id    uuid           not null references hospitals (id),
    code           varchar(32)    not null,
    name           varchar(150)   not null,
    form           varchar(40)    not null,
    strength       varchar(40)    not null,
    price          numeric(12, 2) not null check (price >= 0),
    reorder_level  int            not null default 0 check (reorder_level >= 0),
    active         boolean        not null default true,
    sort_order     int            not null default 0,
    unique (hospital_id, code)
);

create table drug_batches (
    id            uuid primary key,
    hospital_id   uuid         not null references hospitals (id),
    drug_id       uuid         not null references drugs (id),
    batch_no      varchar(40)  not null,
    expiry_date   date         not null,
    quantity      int          not null check (quantity >= 0),
    received_qty  int          not null check (received_qty > 0),
    supplier      varchar(120),
    received_by   uuid         not null references app_users (id),
    received_at   timestamptz  not null default now(),
    version       bigint       not null default 0
);
create index ix_drug_batches_drug on drug_batches (drug_id, expiry_date) where quantity > 0;

-- Every change of stock, with who made it and why.
create table stock_movements (
    id           uuid primary key,
    hospital_id  uuid         not null references hospitals (id),
    drug_id      uuid         not null references drugs (id),
    batch_id     uuid         not null references drug_batches (id),
    kind         varchar(8)   not null check (kind in ('RECEIVE', 'DISPENSE', 'RETURN', 'ADJUST')),
    quantity     int          not null check (quantity <> 0),
    ref_id       uuid,
    note         varchar(300),
    created_by   uuid         not null references app_users (id),
    created_at   timestamptz  not null default now()
);
create index ix_stock_movements_drug on stock_movements (drug_id, created_at desc);

alter table prescriptions add column drug_id uuid references drugs (id);

create table dispense_requests (
    id            uuid primary key,
    hospital_id   uuid         not null references hospitals (id),
    admission_id  uuid         not null references admissions (id),
    status        varchar(10)  not null check (status in ('NEW', 'DISPENSED', 'CANCELLED')),
    note          varchar(300),
    requested_by  uuid         not null references app_users (id),
    requested_at  timestamptz  not null default now(),
    dispensed_by  uuid         references app_users (id),
    dispensed_at  timestamptz,
    request_key   varchar(64),
    version       bigint       not null default 0
);
create index ix_dispense_requests_queue on dispense_requests (hospital_id, status, requested_at);
create unique index ux_dispense_requests_key on dispense_requests (hospital_id, request_key) where request_key is not null;
-- One waiting request per patient.
create unique index ux_dispense_requests_open on dispense_requests (admission_id) where status = 'NEW';

create table dispense_lines (
    id               uuid primary key,
    hospital_id      uuid  not null references hospitals (id),
    request_id       uuid  not null references dispense_requests (id),
    prescription_id  uuid  not null references prescriptions (id),
    drug_id          uuid  not null references drugs (id),
    requested_qty    int   not null check (requested_qty between 1 and 200),
    dispensed_qty    int   not null default 0 check (dispensed_qty between 0 and requested_qty),
    returned_qty     int   not null default 0 check (returned_qty between 0 and dispensed_qty),
    charge_id        uuid  references account_charges (id)
);
create index ix_dispense_lines_request on dispense_lines (request_id);
create index ix_dispense_lines_prescription on dispense_lines (prescription_id);

create table dispense_allocations (
    line_id   uuid not null references dispense_lines (id),
    batch_id  uuid not null references drug_batches (id),
    quantity  int  not null check (quantity > 0),
    returned  int  not null default 0 check (returned between 0 and quantity),
    primary key (line_id, batch_id)
);

create table drug_returns (
    id            uuid primary key,
    hospital_id   uuid         not null references hospitals (id),
    line_id       uuid         not null references dispense_lines (id),
    quantity      int          not null check (quantity > 0),
    reason        varchar(300),
    status        varchar(10)  not null check (status in ('PENDING', 'RECEIVED')),
    requested_by  uuid         not null references app_users (id),
    requested_at  timestamptz  not null default now(),
    received_by   uuid         references app_users (id),
    received_at   timestamptz,
    version       bigint       not null default 0
);
create index ix_drug_returns_pending on drug_returns (hospital_id, requested_at) where status = 'PENDING';

insert into default_drugs (code, name, form, strength, price, reorder_level, sort_order) values
    ('CEFTRIAXONE_1G',  'سيفترياكسون',        'فيال',   '1 جم',    180, 50,  10),
    ('PARACETAMOL_IV',  'باراسيتامول وريد',   'فيال',   '1 جم',    90,  40,  20),
    ('OMEPRAZOLE_40',   'أوميبرازول',         'فيال',   '40 مجم',  75,  20,  30),
    ('METRONIDAZOLE',   'ميترونيدازول',       'محلول',  '500 مجم', 45,  30,  40),
    ('TRAMADOL_50',     'ترامادول',           'أمبول',  '50 مجم',  25,  20,  50),
    ('KETOROLAC_30',    'كيتورولاك',          'أمبول',  '30 مجم',  20,  30,  60),
    ('ONDANSETRON_4',   'أوندانسيترون',       'أمبول',  '4 مجم',   35,  20,  70),
    ('ENOXAPARIN_40',   'إينوكسابارين',       'سرنجة',  '40 مجم',  110, 20,  80),
    ('FUROSEMIDE_20',   'فوروسيميد',          'أمبول',  '20 مجم',  10,  20,  90),
    ('NACL_500',        'محلول ملح 0.9%',     'محلول',  '500 مل',  25,  100, 100),
    ('RINGER_500',      'رينجر',              'محلول',  '500 مل',  30,  100, 110),
    ('GLUCOSE5_500',    'جلوكوز 5%',          'محلول',  '500 مل',  25,  50,  120);

-- Existing hospitals: rooms, procedures, formulary, and their prices in every version of the cash list.
insert into operating_rooms (id, hospital_id, name, active, sort_order)
select gen_random_uuid(), h.id, r.name, true, r.ord from hospitals h cross join (values ('عمليات 1', 1), ('عمليات 2', 2)) as r(name, ord);
insert into procedures (id, hospital_id, code, name_ar, default_minutes, price, active, sort_order)
select gen_random_uuid(), h.id, d.code, d.name_ar, d.default_minutes, d.price, true, d.sort_order from hospitals h cross join default_procedures d;
insert into drugs (id, hospital_id, code, name, form, strength, price, reorder_level, active, sort_order)
select gen_random_uuid(), h.id, d.code, d.name, d.form, d.strength, d.price, d.reorder_level, true, d.sort_order from hospitals h cross join default_drugs d;
insert into price_list_lines (version_id, item_type, item_key, price)
select v.id, 'SURGERY', p.code, p.price from price_list_versions v join price_lists l on l.id = v.price_list_id and l.is_cash
join procedures p on p.hospital_id = v.hospital_id on conflict do nothing;
insert into price_list_lines (version_id, item_type, item_key, price)
select v.id, 'DRUG', d.code, d.price from price_list_versions v join price_lists l on l.id = v.price_list_id and l.is_cash
join drugs d on d.hospital_id = v.hospital_id on conflict do nothing;
