package com.acme.rsvp.finance.expense;

import java.time.OffsetDateTime;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * What an expense was for, kept per fund. A category with a system code is one the application
 * relies on: it cannot be renamed, retired or deleted.
 */
@Entity
@Table(name = "finance_expense_categories")
public class ExpenseCategory {
  /** Needs a description on every line that uses it. */
  public static final String OTHER = "OTHER";
  /** Used by charges, never offered on a receipt. */
  public static final String CATERING = "CATERING";
  /** Used by charges, never offered on a receipt. */
  public static final String CLEANING = "CLEANING";

  @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;
  @Column(name = "department_id", nullable = false)
  private Long departmentId;
  @Column(nullable = false, length = 60)
  private String name;
  /** Null, OTHER, CATERING or CLEANING. */
  @Column(name = "system_code", length = 20)
  private String systemCode;
  @Column(nullable = false)
  private boolean active = true;
  @Column(name = "created_at", nullable = false)
  private OffsetDateTime createdAt = OffsetDateTime.now();

  public Long getId() { return id; }
  public Long getDepartmentId() { return departmentId; }
  public void setDepartmentId(Long departmentId) { this.departmentId = departmentId; }
  public String getName() { return name; }
  public void setName(String name) { this.name = name; }
  public String getSystemCode() { return systemCode; }
  public void setSystemCode(String systemCode) { this.systemCode = systemCode; }
  public boolean isActive() { return active; }
  public void setActive(boolean active) { this.active = active; }
  public OffsetDateTime getCreatedAt() { return createdAt; }
  public boolean isSystem() { return systemCode != null; }
}
