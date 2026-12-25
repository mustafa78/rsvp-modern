package com.acme.rsvp.finance.expense;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface ReceiptRepository extends JpaRepository<Receipt, Long> {
  List<Receipt> findBySubmittedByOrderByIdDesc(Long submittedBy);

  List<Receipt> findAllByOrderByIdDesc();
}
