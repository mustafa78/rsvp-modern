package com.acme.rsvp.finance.expense;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface ExpenseCategoryRepository extends JpaRepository<ExpenseCategory, Long> {
  List<ExpenseCategory> findByDepartmentIdOrderByNameAsc(Long departmentId);
}
