-- M1: patients, admissions, transfers, and the clinic -> reception admission request.

create table hospital_counters (
    hospital_id  uuid        not null references hospitals (id),
    name         varchar(32) not null,
    value        bigint      not null,
    primary key (hospital_id, name)
);

create table patients (
    id           uuid primary key,
    hospital_id  uuid         not null references hospitals (id),
    mrn          varchar(20)  not null,
    full_name    varchar(200) not null,
    national_id  varchar(14),
    birth_date   date,
    gender       varchar(8)   check (gender in ('MALE', 'FEMALE')),
    phone        varchar(20),
    created_at   timestamptz  not null default now(),
    created_by   uuid,
    version      bigint       not null default 0,
    unique (hospital_id, mrn)
);
create unique index ux_patients_national_id on patients (hospital_id, national_id) where national_id is not null;
create index ix_patients_phone on patients (hospital_id, phone);
create index ix_patients_name on patients (hospital_id, lower(full_name) text_pattern_ops);

create table admission_requests (
    id                    uuid primary key,
    hospital_id           uuid         not null references hospitals (id),
    patient_id            uuid         not null references patients (id),
    requested_by          uuid         not null references app_users (id),
    requested_department  varchar(32)  not null references departments (code),
    reason                varchar(500) not null,
    requesting_doctor     varchar(200),
    status                varchar(16)  not null check (status in ('PENDING', 'ADMITTED', 'CANCELLED')),
    admission_id          uuid,
    created_at            timestamptz  not null default now(),
    closed_at             timestamptz,
    version               bigint       not null default 0
);
create index ix_admission_requests_pending on admission_requests (hospital_id, created_at) where status = 'PENDING';
create unique index ux_admission_requests_one_pending on admission_requests (patient_id) where status = 'PENDING';

create table admissions (
    id                uuid primary key,
    hospital_id       uuid         not null references hospitals (id),
    admission_no      varchar(20)  not null,
    patient_id        uuid         not null references patients (id),
    bed_id            uuid         not null references beds (id),
    attending_doctor  varchar(200) not null,
    reason            varchar(500) not null,
    payer_type        varchar(16)  not null check (payer_type in ('CASH', 'CONTRACT')),
    contract_name     varchar(200),
    status            varchar(16)  not null check (status in ('ACTIVE', 'DISCHARGED', 'CANCELLED')),
    admitted_at       timestamptz  not null default now(),
    admitted_by       uuid         not null references app_users (id),
    request_id        uuid         references admission_requests (id),
    request_key       varchar(64),
    cancel_reason     varchar(500),
    ended_at          timestamptz,
    version           bigint       not null default 0,
    unique (hospital_id, admission_no),
    unique (hospital_id, request_key),
    check (payer_type = 'CASH' or contract_name is not null)
);
-- The database itself refuses two active admissions for one patient or one bed.
create unique index ux_admissions_active_patient on admissions (patient_id) where status = 'ACTIVE';
create unique index ux_admissions_active_bed on admissions (bed_id) where status = 'ACTIVE';
create index ix_admissions_active on admissions (hospital_id, admitted_at desc) where status = 'ACTIVE';
create index ix_admissions_patient on admissions (patient_id);

alter table admission_requests add constraint fk_admission_requests_admission foreign key (admission_id) references admissions (id);

create table bed_transfers (
    id              uuid primary key,
    hospital_id     uuid         not null references hospitals (id),
    admission_id    uuid         not null references admissions (id),
    from_bed_id     uuid         not null references beds (id),
    to_bed_id       uuid         not null references beds (id),
    reason          varchar(500) not null,
    transferred_at  timestamptz  not null default now(),
    transferred_by  uuid         not null references app_users (id)
);
create index ix_bed_transfers_admission on bed_transfers (admission_id);

-- New screen: طلب دخول (clinic -> reception handoff).
insert into default_permissions (department_code, screen, action) values
    ('OUTPATIENT', 'ADMISSION_REQUEST', 'VIEW'), ('OUTPATIENT', 'ADMISSION_REQUEST', 'EDIT'),
    ('DOCTOR', 'ADMISSION_REQUEST', 'VIEW'), ('DOCTOR', 'ADMISSION_REQUEST', 'EDIT'),
    ('RECEPTION', 'ADMISSION_REQUEST', 'VIEW'),
    ('ADMIN', 'ADMISSION_REQUEST', 'VIEW');

-- Hospitals created before this migration get the new screen too.
insert into department_permissions (hospital_id, department_code, screen, action)
select h.id, d.department_code, d.screen, d.action
from hospitals h cross join default_permissions d
where d.screen = 'ADMISSION_REQUEST'
on conflict do nothing;
