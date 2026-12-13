-- M3: medication administration, vital signs, fluid balance, nursing notes, diet orders and meals.

-- Prescriptions get a structured frequency so dose times can be computed; the free-text frequency becomes an optional note.
alter table prescriptions add column frequency_code varchar(8) not null default 'Q24H'
    check (frequency_code in ('ONCE', 'Q4H', 'Q6H', 'Q8H', 'Q12H', 'Q24H', 'PRN'));
alter table prescriptions alter column frequency_code drop default;
alter table prescriptions alter column frequency drop not null;

create table dose_records (
    id               uuid primary key,
    hospital_id      uuid         not null references hospitals (id),
    prescription_id  uuid         not null references prescriptions (id),
    admission_id     uuid         not null references admissions (id),
    scheduled_at     timestamptz  not null,
    status           varchar(8)   not null check (status in ('GIVEN', 'SKIPPED', 'VOIDED')),
    reason           varchar(300),
    recorded_by      uuid         not null references app_users (id),
    recorded_at      timestamptz  not null default now(),
    voided_by        uuid         references app_users (id),
    voided_at        timestamptz,
    void_reason      varchar(300),
    version          bigint       not null default 0,
    check (status <> 'SKIPPED' or reason is not null)
);
-- One live record per dose; a voided record frees the dose to be recorded again.
create unique index ux_dose_records_dose on dose_records (prescription_id, scheduled_at) where status <> 'VOIDED';
create index ix_dose_records_window on dose_records (hospital_id, scheduled_at);

create table vital_signs (
    id            uuid primary key,
    hospital_id   uuid          not null references hospitals (id),
    admission_id  uuid          not null references admissions (id),
    measured_at   timestamptz   not null,
    temperature   numeric(4, 1) check (temperature between 30 and 45),
    pulse         int           check (pulse between 20 and 250),
    resp_rate     int           check (resp_rate between 4 and 80),
    bp_systolic   int           check (bp_systolic between 40 and 300),
    bp_diastolic  int           check (bp_diastolic between 20 and 200),
    spo2          int           check (spo2 between 50 and 100),
    pain          int           check (pain between 0 and 10),
    blood_sugar   int           check (blood_sugar between 20 and 800),
    note          varchar(500),
    recorded_by   uuid          not null references app_users (id),
    recorded_at   timestamptz   not null default now()
);
create index ix_vital_signs_admission on vital_signs (admission_id, measured_at desc);

create table fluid_entries (
    id            uuid primary key,
    hospital_id   uuid         not null references hospitals (id),
    admission_id  uuid         not null references admissions (id),
    direction     varchar(8)   not null check (direction in ('INTAKE', 'OUTPUT')),
    kind          varchar(8)   not null check (kind in ('ORAL', 'IV', 'TUBE', 'URINE', 'DRAIN', 'VOMIT', 'STOOL', 'OTHER')),
    amount_ml     int          not null check (amount_ml between 1 and 5000),
    measured_at   timestamptz  not null,
    note          varchar(300),
    recorded_by   uuid         not null references app_users (id)
);
create index ix_fluid_entries_admission on fluid_entries (admission_id, measured_at);

create table nursing_notes (
    id            uuid primary key,
    hospital_id   uuid          not null references hospitals (id),
    admission_id  uuid          not null references admissions (id),
    note          varchar(4000) not null,
    author_id     uuid          not null references app_users (id),
    created_at    timestamptz   not null default now()
);
create index ix_nursing_notes_admission on nursing_notes (admission_id, created_at desc);

create table diet_orders (
    id            uuid primary key,
    hospital_id   uuid         not null references hospitals (id),
    admission_id  uuid         not null references admissions (id),
    diet_type     varchar(16)  not null check (diet_type in ('REGULAR', 'SOFT', 'LIQUID', 'CLEAR_LIQUID', 'DIABETIC', 'LOW_SALT', 'RENAL',
                                                        'LOW_FAT', 'TUBE_FEEDING', 'NPO')),
    note          varchar(300),
    ordered_by    uuid         not null references app_users (id),
    ordered_at    timestamptz  not null default now()
);
create index ix_diet_orders_admission on diet_orders (admission_id, ordered_at desc);

create table meal_records (
    id            uuid primary key,
    hospital_id   uuid         not null references hospitals (id),
    admission_id  uuid         not null references admissions (id),
    meal_date     date         not null,
    meal          varchar(12)  not null check (meal in ('BREAKFAST', 'LUNCH', 'DINNER')),
    status        varchar(12)  not null check (status in ('DELIVERED', 'REFUSED')),
    diet_type     varchar(16)  not null,
    note          varchar(300),
    recorded_by   uuid         not null references app_users (id),
    recorded_at   timestamptz  not null default now(),
    unique (admission_id, meal_date, meal)
);
create index ix_meal_records_day on meal_records (hospital_id, meal_date);
