create table wards (
    id           uuid primary key,
    hospital_id  uuid         not null references hospitals (id),
    name         varchar(100) not null,
    floor        varchar(50)
);
create index ix_wards_hospital on wards (hospital_id);

create table beds (
    id           uuid primary key,
    hospital_id  uuid        not null references hospitals (id),
    ward_id      uuid        not null references wards (id),
    code         varchar(20) not null,
    bed_class    varchar(20) not null,
    status       varchar(16) not null check (status in ('FREE', 'OCCUPIED', 'CLEANING', 'RESERVED')),
    version      bigint      not null default 0,
    unique (hospital_id, code)
);
create index ix_beds_hospital on beds (hospital_id);
create index ix_beds_ward on beds (ward_id);
