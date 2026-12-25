package com.acme.rsvp.finance.expense;

import java.util.List;

import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.acme.rsvp.finance.expense.ExpenseDtos.CategoryDto;
import com.acme.rsvp.finance.expense.ExpenseDtos.SaveCategoryRequest;
import com.acme.rsvp.model.Person;

import jakarta.validation.Valid;

/** Expense screens of the finance API. Same URL rule as FinanceController; each service checks the fund. */
@RestController
@RequestMapping("/api/finance")
public class FinanceExpenseController {

  private final ExpenseCategoryService categories;

  public FinanceExpenseController(ExpenseCategoryService categories) {
    this.categories = categories;
  }

  @GetMapping("/{dept}/expense-categories")
  public List<CategoryDto> categories(@AuthenticationPrincipal Person actor, @PathVariable String dept) {
    return categories.list(actor, dept);
  }

  @PostMapping("/{dept}/expense-categories")
  public CategoryDto createCategory(@AuthenticationPrincipal Person actor, @PathVariable String dept,
      @Valid @RequestBody SaveCategoryRequest req) {
    return categories.create(actor, dept, req);
  }

  @PutMapping("/{dept}/expense-categories/{id}")
  public CategoryDto updateCategory(@AuthenticationPrincipal Person actor, @PathVariable String dept,
      @PathVariable Long id, @Valid @RequestBody SaveCategoryRequest req) {
    return categories.update(actor, dept, id, req);
  }

  @DeleteMapping("/{dept}/expense-categories/{id}")
  public ResponseEntity<Void> deleteCategory(@AuthenticationPrincipal Person actor, @PathVariable String dept,
      @PathVariable Long id) {
    categories.delete(actor, dept, id);
    return ResponseEntity.noContent().build();
  }
}
