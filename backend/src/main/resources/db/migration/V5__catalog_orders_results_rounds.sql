-- M2: service catalog, doctor orders, lab/radiology results, round notes, prescriptions.

create table default_services (
    code        varchar(32)  primary key,
    name_ar     varchar(200) not null,
    name_en     varchar(200),
    category    varchar(16)  not null check (category in ('LAB', 'RADIOLOGY', 'PROCEDURE')),
    specimen    varchar(50),
    sort_order  int          not null
);

create table default_service_parameters (
    service_code  varchar(32)   not null references default_services (code),
    name          varchar(100)  not null,
    unit          varchar(30),
    ref_low       numeric(12, 3),
    ref_high      numeric(12, 3),
    sort_order    int           not null,
    primary key (service_code, name)
);

create table services (
    id           uuid primary key,
    hospital_id  uuid         not null references hospitals (id),
    code         varchar(32)  not null,
    name_ar      varchar(200) not null,
    name_en      varchar(200),
    category     varchar(16)  not null check (category in ('LAB', 'RADIOLOGY', 'PROCEDURE')),
    specimen     varchar(50),
    active       boolean      not null default true,
    sort_order   int          not null default 0,
    unique (hospital_id, code)
);

create table service_parameters (
    id           uuid primary key,
    hospital_id  uuid          not null references hospitals (id),
    service_id   uuid          not null references services (id),
    name         varchar(100)  not null,
    unit         varchar(30),
    ref_low      numeric(12, 3),
    ref_high     numeric(12, 3),
    sort_order   int           not null default 0,
    unique (service_id, name)
);

create table clinical_orders (
    id               uuid primary key,
    hospital_id      uuid          not null references hospitals (id),
    admission_id     uuid          not null references admissions (id),
    patient_id       uuid          not null references patients (id),
    service_id       uuid          not null references services (id),
    category         varchar(16)   not null check (category in ('LAB', 'RADIOLOGY', 'PROCEDURE')),
    priority         varchar(8)    not null check (priority in ('ROUTINE', 'URGENT', 'STAT')),
    priority_rank    int           not null check (priority_rank between 1 and 3),
    note             varchar(500),
    status           varchar(16)   not null check (status in ('ORDERED', 'COLLECTED', 'RESULTED', 'FINAL', 'CANCELLED')),
    ordered_by       uuid          not null references app_users (id),
    ordered_at       timestamptz   not null default now(),
    collected_by     uuid          references app_users (id),
    collected_at     timestamptz,
    resulted_by      uuid          references app_users (id),
    resulted_at      timestamptz,
    approved_by      uuid          references app_users (id),
    approved_at      timestamptz,
    cancelled_by     uuid          references app_users (id),
    cancelled_at     timestamptz,
    cancel_reason    varchar(500),
    acknowledged_by  uuid          references app_users (id),
    acknowledged_at  timestamptz,
    critical         boolean       not null default false,
    result_comment   varchar(4000),
    request_key      varchar(64),
    version          bigint        not null default 0,
    unique (hospital_id, request_key, service_id)
);
create index ix_orders_admission on clinical_orders (admission_id, ordered_at desc);
create index ix_orders_queue on clinical_orders (hospital_id, category, status, priority_rank desc, ordered_at) where status in ('ORDERED', 'COLLECTED', 'RESULTED');
create index ix_orders_unacknowledged on clinical_orders (hospital_id, approved_at desc) where status = 'FINAL' and acknowledged_at is null;
create index ix_orders_request_key on clinical_orders (hospital_id, request_key) where request_key is not null;

create table order_results (
    id            uuid primary key,
    hospital_id   uuid           not null references hospitals (id),
    order_id      uuid           not null references clinical_orders (id),
    name          varchar(100)   not null,
    result_value  varchar(100)   not null,
    unit          varchar(30),
    ref_low       numeric(12, 3),
    ref_high      numeric(12, 3),
    flag          varchar(8)     check (flag in ('NORMAL', 'LOW', 'HIGH')),
    sort_order    int            not null default 0
);
create index ix_order_results_order on order_results (order_id);

create table round_notes (
    id            uuid primary key,
    hospital_id   uuid          not null references hospitals (id),
    admission_id  uuid          not null references admissions (id),
    author_id     uuid          not null references app_users (id),
    note          varchar(4000) not null,
    plan          varchar(2000),
    created_at    timestamptz   not null default now()
);
create index ix_round_notes_admission on round_notes (admission_id, created_at desc);

create table prescriptions (
    id             uuid primary key,
    hospital_id    uuid          not null references hospitals (id),
    admission_id   uuid          not null references admissions (id),
    drug_name      varchar(200)  not null,
    dose           varchar(50)   not null,
    route          varchar(16)   not null check (route in ('ORAL', 'IV', 'IM', 'SC', 'INHALED', 'TOPICAL', 'RECTAL', 'OTHER')),
    frequency      varchar(50)   not null,
    duration_days  int           check (duration_days between 1 and 90),
    instructions   varchar(500),
    status         varchar(16)   not null check (status in ('ACTIVE', 'STOPPED')),
    prescribed_by  uuid          not null references app_users (id),
    prescribed_at  timestamptz   not null default now(),
    stopped_by     uuid          references app_users (id),
    stopped_at     timestamptz,
    stop_reason    varchar(500),
    version        bigint        not null default 0
);
create index ix_prescriptions_admission on prescriptions (admission_id, prescribed_at desc);

-- Default catalog. Reference ranges are general adult values: each hospital's lab should review them.
insert into default_services (code, name_ar, name_en, category, specimen, sort_order) values
    ('CBC',     'صورة دم كاملة',            'Complete blood count',      'LAB', 'دم EDTA', 10),
    ('RBS',     'سكر عشوائي',               'Random blood sugar',        'LAB', 'دم', 20),
    ('FBS',     'سكر صايم',                 'Fasting blood sugar',       'LAB', 'دم', 21),
    ('HBA1C',   'سكر تراكمي',               'HbA1c',                     'LAB', 'دم EDTA', 22),
    ('KFT',     'وظائف كلى',                'Kidney function',           'LAB', 'دم', 30),
    ('LFT',     'وظائف كبد',                'Liver function',            'LAB', 'دم', 31),
    ('ELECT',   'أملاح (صوديوم وبوتاسيوم)', 'Electrolytes',              'LAB', 'دم', 32),
    ('CRP',     'سي آر بي',                 'C-reactive protein',        'LAB', 'دم', 40),
    ('PTINR',   'سيولة (PT/INR)',           'PT / INR',                  'LAB', 'دم سترات', 41),
    ('URINE',   'تحليل بول كامل',           'Urine analysis',            'LAB', 'بول', 50),
    ('TROP',    'تروبونين',                 'Troponin I',                'LAB', 'دم', 60),
    ('CXR',     'أشعة صدر',                 'Chest X-ray',               'RADIOLOGY', null, 100),
    ('US_ABD',  'سونار بطن وحوض',           'Abdomen & pelvis ultrasound', 'RADIOLOGY', null, 110),
    ('CT_BRAIN','أشعة مقطعية على المخ',     'CT brain',                  'RADIOLOGY', null, 120),
    ('CT_ABD',  'أشعة مقطعية على البطن',    'CT abdomen',                'RADIOLOGY', null, 121),
    ('ECG',     'رسم قلب',                  'ECG',                       'PROCEDURE', null, 200),
    ('ECHO',    'إيكو على القلب',           'Echocardiography',          'PROCEDURE', null, 210);

insert into default_service_parameters (service_code, name, unit, ref_low, ref_high, sort_order) values
    ('CBC', 'Hb',  'g/dL',      12.0, 17.5, 1),
    ('CBC', 'WBC', '×10³/µL',   4.0,  11.0, 2),
    ('CBC', 'PLT', '×10³/µL',   150,  450,  3),
    ('RBS', 'Glucose', 'mg/dL', 70,   140,  1),
    ('FBS', 'Glucose', 'mg/dL', 70,   100,  1),
    ('HBA1C', 'HbA1c', '%',     4.0,  5.6,  1),
    ('KFT', 'Creatinine', 'mg/dL', 0.6, 1.3, 1),
    ('KFT', 'Urea', 'mg/dL',    15,   45,   2),
    ('LFT', 'ALT', 'U/L',       7,    56,   1),
    ('LFT', 'AST', 'U/L',       10,   40,   2),
    ('LFT', 'Bilirubin total', 'mg/dL', 0.1, 1.2, 3),
    ('LFT', 'Albumin', 'g/dL',  3.5,  5.0,  4),
    ('ELECT', 'Na', 'mmol/L',   135,  145,  1),
    ('ELECT', 'K', 'mmol/L',    3.5,  5.1,  2),
    ('CRP', 'CRP', 'mg/L',      0,    5,    1),
    ('PTINR', 'PT', 'sec',      11,   13.5, 1),
    ('PTINR', 'INR', null,      0.8,  1.2,  2),
    ('TROP', 'Troponin I', 'ng/mL', 0, 0.04, 1);

-- Hospitals created before this migration get the default catalog too.
insert into services (id, hospital_id, code, name_ar, name_en, category, specimen, active, sort_order)
select gen_random_uuid(), h.id, d.code, d.name_ar, d.name_en, d.category, d.specimen, true, d.sort_order
from hospitals h cross join default_services d;

insert into service_parameters (id, hospital_id, service_id, name, unit, ref_low, ref_high, sort_order)
select gen_random_uuid(), s.hospital_id, s.id, p.name, p.unit, p.ref_low, p.ref_high, p.sort_order
from services s join default_service_parameters p on p.service_code = s.code;
