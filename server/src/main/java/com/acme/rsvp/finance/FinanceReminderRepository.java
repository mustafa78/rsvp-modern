package com.acme.rsvp.finance;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface FinanceReminderRepository extends JpaRepository<FinanceReminder, Long> {
  List<FinanceReminder> findByYearId(Long yearId);
}
