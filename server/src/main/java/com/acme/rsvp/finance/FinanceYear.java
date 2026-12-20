package com.acme.rsvp.finance;

import java.math.BigDecimal;
import java.time.LocalDate;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

/** One financial year of a department, e.g. the FMB year from Shawwal to Ramadan. */
@Entity
@Table(name = "finance_years")
public class FinanceYear {
  public enum Status { DRAFT, OPEN, CLOSED }

  @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;
  @ManyToOne(fetch = FetchType.LAZY, optional = false)
  @JoinColumn(name = "department_id")
  private FinanceDepartment department;
  @Column(nullable = false, length = 30)
  private String label;
  @Column(name = "starts_on", nullable = false)
  private LocalDate startsOn;
  @Column(name = "ends_on", nullable = false)
  private LocalDate endsOn;
  /** Amount for a pledge of exactly one unit. */
  @Column(name = "first_unit_rate", nullable = false)
  private BigDecimal firstUnitRate;
  /** Amount per unit when a pledge is two or more units. */
  @Column(name = "multi_unit_rate", nullable = false)
  private BigDecimal multiUnitRate;
  @Enumerated(EnumType.STRING)
  @Column(nullable = false, length = 10)
  private Status status = Status.DRAFT;

  public Long getId() { return id; }
  public FinanceDepartment getDepartment() { return department; }
  public void setDepartment(FinanceDepartment department) { this.department = department; }
  public String getLabel() { return label; }
  public void setLabel(String label) { this.label = label; }
  public LocalDate getStartsOn() { return startsOn; }
  public void setStartsOn(LocalDate startsOn) { this.startsOn = startsOn; }
  public LocalDate getEndsOn() { return endsOn; }
  public void setEndsOn(LocalDate endsOn) { this.endsOn = endsOn; }
  public BigDecimal getFirstUnitRate() { return firstUnitRate; }
  public void setFirstUnitRate(BigDecimal firstUnitRate) { this.firstUnitRate = firstUnitRate; }
  public BigDecimal getMultiUnitRate() { return multiUnitRate; }
  public void setMultiUnitRate(BigDecimal multiUnitRate) { this.multiUnitRate = multiUnitRate; }
  public Status getStatus() { return status; }
  public void setStatus(Status status) { this.status = status; }
}
