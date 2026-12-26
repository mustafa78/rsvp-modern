package com.acme.rsvp.finance.expense;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import jakarta.persistence.LockModeType;

public interface ReceiptRepository extends JpaRepository<Receipt, Long> {
  /** A person's own receipts, newest first. An expense the fund paid is the fund's, never listed here. */
  List<Receipt> findBySubmittedByAndFundPaidFalseOrderByIdDesc(Long submittedBy);

  /** Every shopper's receipts, newest first, without the expenses the fund paid. */
  List<Receipt> findByFundPaidFalseOrderByIdDesc();

  /** Receipts with a line of this fund in this status, oldest first. */
  @Query("select r from Receipt r where exists (select 1 from ExpenseLine l where l.receiptId = r.id "
      + "and l.departmentId = :departmentId and l.status = :status) order by r.id asc")
  List<Receipt> findWithFundLineInStatus(@Param("departmentId") Long departmentId,
      @Param("status") ExpenseLine.Status status);

  /**
   * The receipt with its row locked (SELECT ... FOR UPDATE) until the transaction ends. Everything
   * that reads a receipt's line statuses and then changes its lines (fix, withdraw, approve, send
   * back, pay) loads it through here, so two such changes never interleave.
   */
  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query("select r from Receipt r where r.id = :id")
  Optional<Receipt> findByIdForUpdate(@Param("id") Long id);
}
