-- CarePath v1 foundation schema (Phase A0).
--
-- facility (tenant root), platform_admin (operator account) and shedlock
-- (distributed scheduler lock). Column shapes are the legacy final shapes:
-- legacy V1 (facility), V20 (verification gate, platform_admin), with the
-- facility type limited to CLINIC/HOSPITAL (LAB/RADIOLOGY_CENTER, legacy V21,
-- are out of scope). Owned by Flyway; Hibernate runs in validate mode.

-- platform_admin: legacy V20. Not an app_user: a platform admin belongs to no tenant.
CREATE TABLE platform_admin (
    id            BIGSERIAL    PRIMARY KEY,
    email         VARCHAR(255) NOT NULL,
    full_name     VARCHAR(200),
    password_hash VARCHAR(100) NOT NULL,
    active        BOOLEAN      NOT NULL DEFAULT TRUE,
    created_at    TIMESTAMPTZ  NOT NULL DEFAULT now(),

    CONSTRAINT ux_platform_admin_email UNIQUE (email)
);

-- facility: legacy V1 columns + V20 verification-gate columns.
CREATE TABLE facility (
    id                  BIGSERIAL    PRIMARY KEY,
    type                VARCHAR(20)  NOT NULL CHECK (type IN ('CLINIC', 'HOSPITAL')),
    name                VARCHAR(200) NOT NULL,
    address             VARCHAR(500),
    lat                 DOUBLE PRECISION,
    lng                 DOUBLE PRECISION,
    phone               VARCHAR(30),
    license_number      VARCHAR(100),
    timezone            VARCHAR(64),
    created_at          TIMESTAMPTZ  NOT NULL DEFAULT now(),
    verification_status VARCHAR(20)  NOT NULL DEFAULT 'PENDING',
    verified_at         TIMESTAMPTZ,
    verified_by         BIGINT       REFERENCES platform_admin (id),
    rejection_reason    TEXT,

    CONSTRAINT ck_facility_verification_status
        CHECK (verification_status IN ('PENDING', 'VERIFIED', 'REJECTED', 'SUSPENDED')),
    -- A rejection always says why.
    CONSTRAINT ck_facility_rejection_reason
        CHECK (verification_status <> 'REJECTED' OR rejection_reason IS NOT NULL)
);

CREATE INDEX ix_facility_verification_status ON facility (verification_status);

-- shedlock: ShedLock JDBC lock table.
CREATE TABLE shedlock (
    name       VARCHAR(64)  PRIMARY KEY,
    lock_until TIMESTAMPTZ  NOT NULL,
    locked_at  TIMESTAMPTZ  NOT NULL,
    locked_by  VARCHAR(255) NOT NULL
);

-- Least-privilege grants for the application role (conditional: the role may
-- not exist in every environment). No DELETE anywhere.
DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'carepath_app') THEN
        GRANT SELECT, INSERT, UPDATE ON facility, platform_admin, shedlock TO carepath_app;
        GRANT USAGE, SELECT ON SEQUENCE facility_id_seq, platform_admin_id_seq TO carepath_app;
    END IF;
END
$$;
