package com.acme.rsvp.finance.expense;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.acme.rsvp.exception.ConflictException;
import com.acme.rsvp.exception.NotFoundException;
import com.acme.rsvp.finance.FinanceAccess;
import com.acme.rsvp.finance.FinanceAccess.Capability;
import com.acme.rsvp.finance.FinanceAuditService;
import com.acme.rsvp.finance.FinanceDepartment;
import com.acme.rsvp.finance.expense.ExpenseDtos.CategoryDto;
import com.acme.rsvp.finance.expense.ExpenseDtos.SaveCategoryRequest;
import com.acme.rsvp.model.Person;

/** Each fund's list of what an expense can be for. */
@Service
@Transactional
public class ExpenseCategoryService {

  private static final String ENTITY = "CATEGORY";

  private final FinanceAccess access;
  private final FinanceAuditService audit;
  private final ExpenseCategoryRepository categories;
  private final ExpenseLineRepository lines;

  public ExpenseCategoryService(FinanceAccess access, FinanceAuditService audit,
      ExpenseCategoryRepository categories, ExpenseLineRepository lines) {
    this.access = access;
    this.audit = audit;
    this.categories = categories;
    this.lines = lines;
  }

  /** Active first, then most used, then by name. */
  @Transactional(readOnly = true)
  public List<CategoryDto> list(Person actor, String dept) {
    FinanceDepartment d = access.require(actor, dept, Capability.EXPENSE_READ);
    Map<Long, Long> uses = lines.countUsesByCategory(d.getId()).stream()
        .collect(Collectors.toMap(ExpenseLineRepository.CategoryUse::getCategoryId,
            ExpenseLineRepository.CategoryUse::getUses));
    return categories.findByDepartmentIdOrderByNameAsc(d.getId()).stream()
        .map(c -> toDto(c, uses.getOrDefault(c.getId(), 0L)))
        .sorted(Comparator.comparing((CategoryDto c) -> !c.active())
            .thenComparing(Comparator.comparingLong(CategoryDto::uses).reversed()))
        .toList();
  }

  public CategoryDto create(Person actor, String dept, SaveCategoryRequest req) {
    FinanceDepartment d = access.require(actor, dept, Capability.EXPENSE_SETUP);
    String name = req.name().trim();
    requireNameFree(d, name);
    ExpenseCategory c = new ExpenseCategory();
    c.setDepartmentId(d.getId());
    c.setName(name);
    c.setActive(req.active() == null || req.active());
    categories.save(c);
    CategoryDto after = toDto(c, 0);
    audit.record(d, ENTITY, c.getId(), "CREATE", null, after, actor);
    return after;
  }

  public CategoryDto update(Person actor, String dept, Long id, SaveCategoryRequest req) {
    FinanceDepartment d = access.require(actor, dept, Capability.EXPENSE_SETUP);
    ExpenseCategory c = category(d, id);
    if (c.isSystem()) {
      throw new ConflictException("This category is built in and cannot be changed.");
    }
    CategoryDto before = toDto(c, lines.countByCategoryId(c.getId()));
    String name = req.name().trim();
    if (!name.equalsIgnoreCase(c.getName())) requireNameFree(d, name);
    c.setName(name);
    if (req.active() != null) c.setActive(req.active());
    categories.save(c);
    CategoryDto after = toDto(c, before.uses());
    audit.record(d, ENTITY, c.getId(), "UPDATE", before, after, actor);
    return after;
  }

  public void delete(Person actor, String dept, Long id) {
    FinanceDepartment d = access.require(actor, dept, Capability.EXPENSE_SETUP);
    ExpenseCategory c = category(d, id);
    if (c.isSystem()) {
      throw new ConflictException("This category is built in and cannot be deleted.");
    }
    long uses = lines.countByCategoryId(c.getId());
    if (uses > 0) {
      throw new ConflictException("This category has been used. Retire it instead.");
    }
    CategoryDto before = toDto(c, uses);
    categories.delete(c);
    audit.record(d, ENTITY, id, "DELETE", before, null, actor);
  }

  /** For a shopper's receipt line: the category must be active, in this fund, and not one only charges use. */
  @Transactional(readOnly = true)
  public ExpenseCategory requireUsable(FinanceDepartment d, Long categoryId) {
    ExpenseCategory c = categoryId == null ? null
        : categories.findByIdAndDepartmentId(categoryId, d.getId()).orElse(null);
    if (c == null || !c.isActive()
        || ExpenseCategory.CATERING.equals(c.getSystemCode())
        || ExpenseCategory.CLEANING.equals(c.getSystemCode())) {
      throw new IllegalArgumentException("Choose a category from the list.");
    }
    return c;
  }

  private ExpenseCategory category(FinanceDepartment d, Long id) {
    return categories.findByIdAndDepartmentId(id, d.getId())
        .orElseThrow(() -> new NotFoundException("Category not found"));
  }

  private void requireNameFree(FinanceDepartment d, String name) {
    if (categories.existsByDepartmentIdAndNameIgnoreCase(d.getId(), name)) {
      throw new IllegalArgumentException("A category called " + name + " already exists.");
    }
  }

  private static CategoryDto toDto(ExpenseCategory c, long uses) {
    return new CategoryDto(c.getId(), c.getName(), c.isActive(), c.isSystem(),
        ExpenseCategory.OTHER.equals(c.getSystemCode()), uses);
  }
}
