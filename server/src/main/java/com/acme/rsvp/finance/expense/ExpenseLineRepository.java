package com.acme.rsvp.finance.expense;

import java.util.Collection;
import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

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
}
