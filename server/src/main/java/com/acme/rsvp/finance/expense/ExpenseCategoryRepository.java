package com.acme.rsvp.finance.expense;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface ExpenseCategoryRepository extends JpaRepository<ExpenseCategory, Long> {
  List<ExpenseCategory> findByDepartmentIdOrderByNameAsc(Long departmentId);

  Optional<ExpenseCategory> findByIdAndDepartmentId(Long id, Long departmentId);

  boolean existsByDepartmentIdAndNameIgnoreCase(Long departmentId, String name);
}
