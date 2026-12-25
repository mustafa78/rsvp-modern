package com.acme.rsvp.finance.expense;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface ReceiptFileRepository extends JpaRepository<ReceiptFile, Long> {
  List<ReceiptFile> findByReceiptIdOrderByIdAsc(Long receiptId);
}
