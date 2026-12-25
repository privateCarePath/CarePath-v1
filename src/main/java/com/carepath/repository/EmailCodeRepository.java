package com.carepath.repository;

import com.carepath.domain.EmailCode;

import org.springframework.data.jpa.repository.JpaRepository;

/** Codes that confirm an email. Unscoped: read only for a login that was itself read in the bound clinic. */
public interface EmailCodeRepository extends JpaRepository<EmailCode, Long> {
}
