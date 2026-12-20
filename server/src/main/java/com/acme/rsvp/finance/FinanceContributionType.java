package com.acme.rsvp.finance;

import java.math.BigDecimal;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** A kind of one-off contribution, with the amount usually asked for it. */
@Entity
@Table(name = "finance_contribution_types")
public class FinanceContributionType {
  @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;
  @Column(name = "department_id", nullable = false)
  private Long departmentId;
  @Column(nullable = false, length = 30)
  private String code;
  @Column(nullable = false, length = 100)
  private String name;
  @Column(name = "suggested_amount", nullable = false)
  private BigDecimal suggestedAmount;
  @Column(name = "sort_order", nullable = false)
  private int sortOrder;
  @Column(nullable = false)
  private boolean active = true;

  public Long getId() { return id; }
  public Long getDepartmentId() { return departmentId; }
  public String getCode() { return code; }
  public String getName() { return name; }
  public BigDecimal getSuggestedAmount() { return suggestedAmount; }
  public boolean isActive() { return active; }
}
