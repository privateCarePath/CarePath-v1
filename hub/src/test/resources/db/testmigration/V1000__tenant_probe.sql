-- TEST-ONLY table used by the tenant isolation tests. Never part of main migrations.
CREATE TABLE tenant_probe (
    id          BIGSERIAL    PRIMARY KEY,
    facility_id BIGINT       NOT NULL REFERENCES facility (id),
    label       VARCHAR(100) NOT NULL
);
