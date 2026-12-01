package com.acme.rsvp.finance;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface FinancePledgeRepository extends JpaRepository<FinancePledge, Long> {
  List<FinancePledge> findByYearId(Long yearId);
  Optional<FinancePledge> findByYearIdAndPersonIdAndKind(Long yearId, Long personId, FinancePledge.Kind kind);
}
