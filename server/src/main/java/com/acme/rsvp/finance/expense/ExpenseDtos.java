package com.acme.rsvp.finance.expense;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** Request and response shapes for the expense endpoints under /api/finance. */
public final class ExpenseDtos {
  private ExpenseDtos() {}

  /** `system`: has a system code. `other`: the one that needs a description. `uses`: expense lines using it. */
  public record CategoryDto(Long id, String name, boolean active, boolean system, boolean other, long uses) {}

  /** `active` null leaves it as it is (a new category starts active). */
  public record SaveCategoryRequest(@NotBlank @Size(max = 60) String name, Boolean active) {}
}
