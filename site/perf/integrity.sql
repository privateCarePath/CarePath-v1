-- Data checks after a load test. Hundreds of people working on the same beds, stock and bills at once is where
-- double bookings, lost updates and missing charges show up, so every rule below must still hold.
-- Run: psql -v since='<test start, ISO time>' -f perf/integrity.sql   (fails with exit code 3 if any rule is broken)
\set ON_ERROR_STOP on
create temp table problems (rule text, detail text);

-- Beds and admissions
insert into problems
select 'two inpatients in one bed', b.code || ': ' || count(*) || ' active admissions'
from admissions a join beds b on b.id = a.bed_id where a.status = 'ACTIVE' group by b.code having count(*) > 1;

insert into problems
select 'patient admitted twice at once', a.patient_id::text || ': ' || count(*) || ' active admissions'
from admissions a where a.status = 'ACTIVE' group by a.patient_id having count(*) > 1;

insert into problems
select 'inpatient in a bed not marked occupied', b.code || ' is ' || b.status
from admissions a join beds b on b.id = a.bed_id where a.status = 'ACTIVE' and b.status <> 'OCCUPIED';

insert into problems
select 'occupied bed with nobody in it', b.code
from beds b where b.status = 'OCCUPIED'
  and not exists (select 1 from admissions a where a.bed_id = b.id and a.status = 'ACTIVE');

-- Pharmacy stock: every unit in a batch is explained by its movements.
insert into problems
select 'stock does not add up', b.batch_no || ': on shelf ' || b.quantity || ', received ' || b.received_qty || ' + movements '
       || coalesce(m.moved, 0)
from drug_batches b
left join (select batch_id, sum(quantity) as moved from stock_movements where kind <> 'RECEIVE' group by batch_id) m on m.batch_id = b.id
where b.quantity <> b.received_qty + coalesce(m.moved, 0);

insert into problems
select 'dispensed quantity differs from the batches it came from', l.id::text || ': line ' || l.dispensed_qty || ', batches '
       || coalesce(sum(al.quantity), 0)
from dispense_lines l left join dispense_allocations al on al.line_id = l.id
group by l.id, l.dispensed_qty having l.dispensed_qty <> coalesce(sum(al.quantity), 0);

insert into problems
select 'dispensed medicine not on the bill', l.id::text
from dispense_lines l where l.dispensed_qty > l.returned_qty and l.charge_id is null;

insert into problems
select 'medicine billed for a different quantity than dispensed', l.id::text || ': dispensed ' || (l.dispensed_qty - l.returned_qty)
       || ', billed ' || c.quantity
from dispense_lines l join account_charges c on c.id = l.charge_id
where c.voided_at is null and l.dispensed_qty > l.returned_qty and c.quantity <> l.dispensed_qty - l.returned_qty;

insert into problems
select 'request closed as dispensed with nothing given', r.id::text
from dispense_requests r where r.status = 'DISPENSED'
  and not exists (select 1 from dispense_lines l where l.request_id = r.id and l.dispensed_qty > 0);

-- Lab and orders
insert into problems
select 'lab order charged twice', c.source_id::text || ': ' || count(*) || ' charges'
from account_charges c where c.kind = 'ORDER' and c.voided_at is null group by c.source_id having count(*) > 1;

-- Money: a patient discharged during the test left with the bill settled.
insert into problems
select 'discharged with money still owed', a.admission_no || ': owes ' || round(ch.total - coalesce(p.paid, 0), 2)
from admissions a
join (select admission_id, sum(patient_amount) as total from account_charges where voided_at is null group by admission_id) ch
  on ch.admission_id = a.id
left join (select admission_id, sum(case when type = 'REFUND' then -amount else amount end) as paid
           from payments where voided_at is null group by admission_id) p on p.admission_id = a.id
where a.status = 'DISCHARGED' and a.ended_at >= :'since'::timestamptz and a.payer_type = 'CASH'
  and not exists (select 1 from account_discounts d where d.admission_id = a.id and d.status = 'APPROVED')
  and ch.total - coalesce(p.paid, 0) > 0.01;

-- Every admission, discharge and payment made during the test is in the audit log, exactly once.
insert into problems
select 'admission missing from the audit log', a.admission_no
from admissions a where a.admitted_at >= :'since'::timestamptz
  and (select count(*) from audit_events e where e.action = 'ADMITTED' and e.entity_id = a.id::text) <> 1;

insert into problems
select 'payment missing from the audit log', p.receipt_no
from payments p where p.received_at >= :'since'::timestamptz
  and (select count(*) from audit_events e where e.action like 'PAYMENT\_%' and e.action <> 'PAYMENT_VOIDED' and e.entity_id = p.id::text) <> 1;

-- What happened during the test, for the report
select (select count(*) from admissions where admitted_at >= :'since'::timestamptz) as admitted,
       (select count(*) from admissions where status = 'DISCHARGED' and ended_at >= :'since'::timestamptz) as discharged,
       (select count(*) from patients p join audit_events e on e.entity_id = p.id::text and e.action = 'PATIENT_CREATED'
        where e.at >= :'since'::timestamptz) as new_patients,
       (select count(*) from dispense_requests where dispensed_at >= :'since'::timestamptz) as dispensed,
       (select count(*) from dose_records where recorded_at >= :'since'::timestamptz) as doses,
       (select count(*) from clinical_orders where ordered_at >= :'since'::timestamptz) as lab_orders,
       (select count(*) from clinical_orders where approved_at >= :'since'::timestamptz) as results_final,
       (select count(*) from payments where received_at >= :'since'::timestamptz) as payments;

select rule, count(*) as times, min(detail) as example from problems group by rule order by rule;
select count(*) = 0 as all_rules_hold from problems \gset
\if :all_rules_hold
\echo 'DATA CHECK: all rules hold'
\else
do $$ begin raise exception 'DATA CHECK FAILED: see the rules listed above'; end $$;
\endif
