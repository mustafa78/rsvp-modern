package com.acme.rsvp.finance;

import java.util.Collection;
import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface FinancePostDatedCheckRepository extends JpaRepository<FinancePostDatedCheck, Long> {
  List<FinancePostDatedCheck> findByYearIdOrderByCheckDateAscIdAsc(Long yearId);
  List<FinancePostDatedCheck> findByYearIdAndPersonIdOrderByCheckDateAscIdAsc(Long yearId, Long personId);
  List<FinancePostDatedCheck> findByYearIdAndStatus(Long yearId, FinancePostDatedCheck.Status status);
  List<FinancePostDatedCheck> findByYearIdInAndStatus(Collection<Long> yearIds, FinancePostDatedCheck.Status status);
  List<FinancePostDatedCheck> findByPaymentIdIn(Collection<Long> paymentIds);
  boolean existsByPaymentId(Long paymentId);
  boolean existsByContributionId(Long contributionId);
}
