package com.acme.rsvp.finance.expense;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface ExpenseLineRepository extends JpaRepository<ExpenseLine, Long> {
  List<ExpenseLine> findByReceiptIdOrderByIdAsc(Long receiptId);
}
