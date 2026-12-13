-- Load-test data: a 200-bed hospital about a year into use, plus one login per member of staff.
-- 8 wards x 25 beds, 170 inpatients with medicines, 20,000 patients on file, 6,000 past admissions with bills,
-- and 1,000 staff accounts named lt-<role>-<n> (440 nurses, 200 doctors, 80 each of reception, pharmacy, lab and finance,
-- 40 outpatient clerks), all with the password given as: psql -v pw=...
-- Works on the dev demo hospital and on a fresh production install (one hospital, made by the bootstrap command).
-- NEVER run it on a hospital's real data: it is for a test install that is wiped afterwards.
\set ON_ERROR_STOP on
-- Which hospital: the only one, or the one named with -v hospital='<name>'.
\if :{?hospital}
\else
\set hospital ''
\endif
begin;
create temp table ctx as
select h.id as hospital_id,
       (select u.id from app_users u join user_departments d on d.user_id = u.id
        where u.hospital_id = h.id and d.department_code = 'ADMIN' order by u.created_at limit 1) as user_id
from hospitals h
where h.name = :'hospital' or (:'hospital' = '' and (select count(*) from hospitals) = 1);
do $$ begin
  if (select count(*) from ctx) <> 1 then
    raise exception 'pick one hospital: an install with a single hospital, or psql -v hospital=<its name>';
  end if;
  if exists (select 1 from app_users where username like 'lt-%') then raise exception 'load-test data is already here'; end if;
end $$;

-- Staff: one BCrypt hash (same cost as the app) shared by every test account.
select exists (select 1 from pg_extension where extname = 'pgcrypto') as had_pgcrypto \gset
create extension if not exists pgcrypto;
create temp table pw as select crypt(:'pw', gen_salt('bf', 12)) as hash;
\if :had_pgcrypto
\else
drop extension pgcrypto;
\endif
create temp table staff_roles (code text, dept text, n int);
insert into staff_roles values ('nurse', 'NURSE', 440), ('doctor', 'DOCTOR', 200), ('reception', 'RECEPTION', 80),
  ('outpatient', 'OUTPATIENT', 40), ('pharmacy', 'PHARMACY', 80), ('lab', 'LAB', 80), ('finance', 'FINANCE', 80);
create temp table staff as
select gen_random_uuid() as id, r.code, r.dept, g from staff_roles r cross join lateral generate_series(1, r.n) g;
insert into app_users (id, hospital_id, username, full_name, password_hash, status)
select s.id, c.hospital_id, 'lt-' || s.code || '-' || s.g, 'موظف اختبار ' || s.code || ' ' || s.g, (select hash from pw), 'ACTIVE'
from staff s, ctx c;
insert into user_departments (user_id, department_code) select id, dept from staff;

insert into wards (id, hospital_id, name, floor)
select gen_random_uuid(), c.hospital_id, 'قسم ' || g, 'الدور ' || (g + 3) from ctx c, generate_series(1, 8) g;

insert into beds (id, hospital_id, ward_id, code, bed_class, status)
select gen_random_uuid(), w.hospital_id, w.id, 'L' || row_number() over () , (array['FIRST','SECOND','ICU','SUITE'])[1 + (b % 4)], 'FREE'
from wards w join ctx c on c.hospital_id = w.hospital_id cross join generate_series(1, 25) b where w.name like 'قسم %';

insert into patients (id, hospital_id, mrn, full_name, gender, phone, created_by)
select gen_random_uuid(), c.hospital_id, 'P' || g, (array['أحمد','محمد','سارة','منى','خالد','هبة','يوسف','نور'])[1 + g % 8] || ' ' ||
       (array['حسن','علي','إبراهيم','محمود','سالم','فؤاد','عادل','رمضان'])[1 + (g / 8) % 8] || ' ' || g,
       case when g % 2 = 0 then 'MALE' else 'FEMALE' end, '010' || lpad(g::text, 8, '0'), c.user_id
from ctx c, generate_series(1, 20000) g;

-- Past stays: discharged, with a few lines each on the bill.
create temp table past as
select gen_random_uuid() as id, s.patient_id, row_number() over (order by s.mrn) as n from (
  select p.id as patient_id, p.mrn from patients p join ctx c on c.hospital_id = p.hospital_id where p.mrn like 'P%' order by p.mrn limit 6000) s;
insert into admissions (id, hospital_id, admission_no, patient_id, bed_id, attending_doctor, reason, payer_type, status, admitted_at, admitted_by, ended_at)
select x.id, c.hospital_id, 'H-' || x.n, x.patient_id, (select id from beds where code = 'L' || (1 + x.n % 200)), 'د. سامي', 'بيانات اختبار', 'CASH', 'DISCHARGED',
       now() - ((x.n % 360) || ' days')::interval - interval '5 days', c.user_id, now() - ((x.n % 360) || ' days')::interval
from past x, ctx c;
insert into account_charges (id, hospital_id, admission_id, kind, description, quantity, unit_price, amount, charged_at, charged_by,
                             item_type, item_key, contract_discount, payer_amount, patient_amount)
select gen_random_uuid(), c.hospital_id, x.id, 'MANUAL', 'بند ' || k, 1, 100 * k, 100 * k, now() - ((x.n % 360) || ' days')::interval, c.user_id,
       null, null, 0, 0, 100 * k
from past x, ctx c, generate_series(1, 5) k;

-- Current inpatients: 170 of the 200 beds.
create temp table cur as
select gen_random_uuid() as id, s.patient_id, row_number() over (order by s.mrn desc) as n from (
  select p.id as patient_id, p.mrn from patients p join ctx c on c.hospital_id = p.hospital_id where p.mrn like 'P%' order by p.mrn desc limit 170) s;
insert into admissions (id, hospital_id, admission_no, patient_id, bed_id, attending_doctor, reason, payer_type, status, admitted_at, admitted_by)
select x.id, c.hospital_id, 'C-' || x.n, x.patient_id, (select id from beds where code = 'L' || x.n), 'د. سامي', 'بيانات اختبار', 'CASH', 'ACTIVE',
       now() - ((x.n % 9) || ' days')::interval, c.user_id
from cur x, ctx c;
update beds set status = 'OCCUPIED' where code in (select 'L' || n from cur);

insert into prescriptions (id, hospital_id, admission_id, drug_name, dose, route, frequency_code, status, prescribed_by, prescribed_at, drug_id)
select gen_random_uuid(), c.hospital_id, x.id, d.name || ' ' || d.strength, d.strength, 'IV', (array['Q8H','Q12H','Q24H','PRN'])[1 + (x.n + k) % 4],
       'ACTIVE', c.user_id, now() - interval '20 hours', d.id
from cur x, ctx c, generate_series(1, 4) k
join lateral (select * from drugs dd where dd.hospital_id = (select hospital_id from ctx) order by dd.sort_order offset k limit 1) d on true;

insert into account_charges (id, hospital_id, admission_id, kind, description, quantity, unit_price, amount, charged_by,
                             item_type, item_key, contract_discount, payer_amount, patient_amount)
select gen_random_uuid(), c.hospital_id, x.id, 'MANUAL', 'بند ' || k, 1, 150, 150, c.user_id, null, null, 0, 0, 150
from cur x, ctx c, generate_series(1, 6) k;

insert into drug_batches (id, hospital_id, drug_id, batch_no, expiry_date, quantity, received_qty, received_by)
select gen_random_uuid(), d.hospital_id, d.id, 'LT-' || d.code, current_date + 200, 5000, 5000, (select user_id from ctx) from drugs d
where d.hospital_id = (select hospital_id from ctx);
commit;
analyze;
select (select count(*) from app_users where username like 'lt-%') staff, (select count(*) from patients) patients, (select count(*) from admissions) admissions, (select count(*) from account_charges) charges,
       (select count(*) from prescriptions) prescriptions;
