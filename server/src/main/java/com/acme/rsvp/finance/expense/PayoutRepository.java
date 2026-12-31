package com.acme.rsvp.finance.expense;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import jakarta.persistence.LockModeType;

public interface PayoutRepository extends JpaRepository<Payout, Long> {
  List<Payout> findByDepartmentIdOrderByPaidOnDescIdDesc(Long departmentId);

  List<Payout> findByDepartmentIdAndPaidOnBetweenOrderByPaidOnDescIdDesc(Long departmentId, LocalDate from,
      LocalDate to);

  /** The payout with its row locked until the transaction ends, so it cannot be voided twice. */
  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query("select p from Payout p where p.id = :id")
  Optional<Payout> findByIdForUpdate(@Param("id") Long id);
}
