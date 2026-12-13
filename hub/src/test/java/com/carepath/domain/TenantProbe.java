package com.carepath.domain;

import org.hibernate.annotations.Filter;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** Test-only tenant-scoped entity (table created by the test-only V1000 migration). */
@Entity
@Table(name = "tenant_probe")
@Filter(name = TenantScopedEntity.FILTER_NAME, condition = TenantScopedEntity.TENANT_FILTER_CONDITION)
public class TenantProbe extends TenantScopedEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "label", nullable = false, length = 100)
    private String label;

    public Long getId() {
        return id;
    }

    public String getLabel() {
        return label;
    }

    public void setLabel(String label) {
        this.label = label;
    }
}
