package com.acme.rsvp.finance.expense;

import java.util.Collection;
import java.time.LocalDate;
import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.acme.rsvp.finance.expense.ExpenseLine.Status;

import jakarta.persistence.LockModeType;

public interface ExpenseLineRepository extends JpaRepository<ExpenseLine, Long> {
  List<ExpenseLine> findByReceiptIdOrderByIdAsc(Long receiptId);

  List<ExpenseLine> findByReceiptIdInOrderByIdAsc(Collection<Long> receiptIds);

  long countByCategoryId(Long categoryId);

  /** How many lines use each of a fund's categories; categories with none are absent. */
  @Query("select l.categoryId as categoryId, count(l) as uses from ExpenseLine l "
      + "where l.departmentId = :departmentId group by l.categoryId")
  List<CategoryUse> countUsesByCategory(@Param("departmentId") Long departmentId);

  interface CategoryUse {
    Long getCategoryId();
    long getUses();
  }

  /** A fund's lines in one status, oldest expense first. */
  List<ExpenseLine> findByDepartmentIdAndStatusOrderByExpenseDateAscIdAsc(Long departmentId, Status status);

  /**
   * A fund's lines, newest expense first. A null filter matches every line. With a year: the lines
   * counted in it, and the lines counted in no year yet (waiting or sent back) dated within
   * `yearStart` to `yearEnd`, so a receipt does not vanish from the year's list until it is approved.
   */
  @Query("select l from ExpenseLine l where l.departmentId = :departmentId "
      + "and (:yearId is null or l.yearId = :yearId "
      + "  or (l.yearId is null and l.expenseDate between :yearStart and :yearEnd)) "
      + "and (:status is null or l.status = :status) "
      + "and (:categoryId is null or l.categoryId = :categoryId) "
      + "order by l.expenseDate desc, l.id desc")
  List<ExpenseLine> search(@Param("departmentId") Long departmentId, @Param("yearId") Long yearId,
      @Param("yearStart") LocalDate yearStart, @Param("yearEnd") LocalDate yearEnd,
      @Param("status") Status status, @Param("categoryId") Long categoryId);

  long countByYearIdAndStatus(Long yearId, Status status);

  /** Receipts with a line of this fund in this status. */
  @Query("select count(distinct l.receiptId) from ExpenseLine l "
      + "where l.departmentId = :departmentId and l.status = :status")
  long countReceiptsInStatus(@Param("departmentId") Long departmentId, @Param("status") Status status);

  /** People owed a line of this fund in this status. */
  @Query("select count(distinct l.payeePersonId) from ExpenseLine l "
      + "where l.departmentId = :departmentId and l.status = :status and l.payeePersonId is not null")
  long countPayeesInStatus(@Param("departmentId") Long departmentId, @Param("status") Status status);

  /**
   * The receipts these lines belong to, read without loading the lines, so that the receipts can be
   * locked before any line status is read.
   */
  @Query("select distinct l.receiptId from ExpenseLine l where l.id in :ids and l.receiptId is not null")
  List<Long> findReceiptIdsOfLines(@Param("ids") Collection<Long> ids);

  /** As findReceiptIdsOfLines, for the lines a payout paid. */
  @Query("select distinct l.receiptId from ExpenseLine l where l.payoutId = :payoutId and l.receiptId is not null")
  List<Long> findReceiptIdsOfPayout(@Param("payoutId") Long payoutId);

  /** The lines, each row locked (SELECT ... FOR UPDATE) until the transaction ends, in id order. */
  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query("select l from ExpenseLine l where l.id in :ids order by l.id")
  List<ExpenseLine> findByIdInForUpdate(@Param("ids") Collection<Long> ids);

  List<ExpenseLine> findByPayoutIdOrderByIdAsc(Long payoutId);

  /** The lines a payout paid, locked as findByIdInForUpdate. */
  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query("select l from ExpenseLine l where l.payoutId = :payoutId order by l.id")
  List<ExpenseLine> findByPayoutIdForUpdate(@Param("payoutId") Long payoutId);
}
