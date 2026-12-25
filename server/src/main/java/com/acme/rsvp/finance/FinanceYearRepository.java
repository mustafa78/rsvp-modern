package com.acme.rsvp.finance;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import jakarta.persistence.LockModeType;

public interface FinanceYearRepository extends JpaRepository<FinanceYear, Long> {
  List<FinanceYear> findByDepartmentIdOrderByStartsOnDesc(Long departmentId);
  /** The year before the one starting on the given date. */
  Optional<FinanceYear> findFirstByDepartmentIdAndStartsOnBeforeOrderByStartsOnDesc(Long departmentId, LocalDate before);
  boolean existsByDepartmentIdAndLabel(Long departmentId, String label);
  /** The department's years in one status, latest start first. */
  List<FinanceYear> findByDepartmentIdAndStatusOrderByStartsOnDesc(Long departmentId, FinanceYear.Status status);

  /**
   * The years, each row locked until the transaction ends, in id order. Closing a year and voiding a
   * payout both take this lock, so a void cannot make a line owed again in a year being closed.
   */
  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query("select y from FinanceYear y where y.id in :ids order by y.id")
  List<FinanceYear> findByIdInForUpdate(@Param("ids") Collection<Long> ids);

  /**
   * Every year of the department, each row locked until the transaction ends, in id order. Approving
   * and recording an expense paid from the fund take this lock before choosing a year, so a year
   * cannot close between that choice and the commit.
   */
  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query("select y from FinanceYear y where y.department.id = :departmentId order by y.id")
  List<FinanceYear> findByDepartmentIdForUpdate(@Param("departmentId") Long departmentId);
}
