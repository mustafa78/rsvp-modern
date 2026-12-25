package com.acme.rsvp.finance.expense;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import jakarta.persistence.LockModeType;

public interface ReceiptRepository extends JpaRepository<Receipt, Long> {
  List<Receipt> findBySubmittedByOrderByIdDesc(Long submittedBy);

  List<Receipt> findAllByOrderByIdDesc();

  /**
   * The receipt with its row locked (SELECT ... FOR UPDATE) until the transaction ends. Everything
   * that reads a receipt's line statuses and then changes its lines (fix, withdraw, approve, send
   * back, pay) loads it through here, so two such changes never interleave.
   */
  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query("select r from Receipt r where r.id = :id")
  Optional<Receipt> findByIdForUpdate(@Param("id") Long id);
}
