package com.acme.rsvp.finance;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface FinancePaymentRepository extends JpaRepository<FinancePayment, Long> {
  List<FinancePayment> findByYearId(Long yearId);
  List<FinancePayment> findByYearIdAndPersonIdOrderByPaidOnDescIdDesc(Long yearId, Long personId);
  List<FinancePayment> findByYearIdAndPersonIdAndKind(Long yearId, Long personId, FinancePayment.Kind kind);
  boolean existsByContributionId(Long contributionId);
}
