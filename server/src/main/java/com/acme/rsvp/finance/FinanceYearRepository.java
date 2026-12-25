package com.acme.rsvp.finance;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface FinanceYearRepository extends JpaRepository<FinanceYear, Long> {
  List<FinanceYear> findByDepartmentIdOrderByStartsOnDesc(Long departmentId);
  /** The year before the one starting on the given date. */
  Optional<FinanceYear> findFirstByDepartmentIdAndStartsOnBeforeOrderByStartsOnDesc(Long departmentId, LocalDate before);
  boolean existsByDepartmentIdAndLabel(Long departmentId, String label);
  /** The department's years in one status, latest start first. */
  List<FinanceYear> findByDepartmentIdAndStatusOrderByStartsOnDesc(Long departmentId, FinanceYear.Status status);
}
