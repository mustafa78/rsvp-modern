package com.acme.rsvp.finance;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface FinanceContributionRepository extends JpaRepository<FinanceContribution, Long> {
  List<FinanceContribution> findByYearIdOrderByForDateDescIdDesc(Long yearId);
  List<FinanceContribution> findByYearIdAndPersonIdOrderByForDateDescIdDesc(Long yearId, Long personId);
}
