package com.acme.rsvp.finance;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;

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

/** What one family has committed for a year: its takhmeen, or its Zabihat contribution. */
@Entity
@Table(name = "finance_pledges")
public class FinancePledge {
  public enum Kind { TAKHMEEN, ZABIHAT }

  @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;
  @ManyToOne(fetch = FetchType.LAZY, optional = false)
  @JoinColumn(name = "year_id")
  private FinanceYear year;
  /** The head of family. */
  @Column(name = "person_id", nullable = false)
  private Long personId;
  @Enumerated(EnumType.STRING)
  @Column(nullable = false, length = 20)
  private Kind kind;
  private BigDecimal units;
  /** What the unit rule gives for these units; null when the rule does not apply. */
  @Column(name = "calculated_amount")
  private BigDecimal calculatedAmount;
  @Column(nullable = false)
  private BigDecimal amount;
  @Column(name = "override_reason", length = 255)
  private String overrideReason;
  @Column(length = 500)
  private String note;
  /** Came from the spreadsheet import and has not been touched by hand since. */
  @Column(nullable = false)
  private boolean imported;
  @Column(name = "pledged_on", nullable = false)
  private LocalDate pledgedOn;
  @Column(name = "pledged_by")
  private Long pledgedBy;
  @Column(name = "created_at", nullable = false)
  private OffsetDateTime createdAt = OffsetDateTime.now();
  @Column(name = "updated_at", nullable = false)
  private OffsetDateTime updatedAt = OffsetDateTime.now();
  @Column(name = "updated_by")
  private Long updatedBy;

  public Long getId() { return id; }
  public FinanceYear getYear() { return year; }
  public void setYear(FinanceYear year) { this.year = year; }
  public Long getPersonId() { return personId; }
  public void setPersonId(Long personId) { this.personId = personId; }
  public Kind getKind() { return kind; }
  public void setKind(Kind kind) { this.kind = kind; }
  public BigDecimal getUnits() { return units; }
  public void setUnits(BigDecimal units) { this.units = units; }
  public BigDecimal getCalculatedAmount() { return calculatedAmount; }
  public void setCalculatedAmount(BigDecimal calculatedAmount) { this.calculatedAmount = calculatedAmount; }
  public BigDecimal getAmount() { return amount; }
  public void setAmount(BigDecimal amount) { this.amount = amount; }
  public String getOverrideReason() { return overrideReason; }
  public void setOverrideReason(String overrideReason) { this.overrideReason = overrideReason; }
  public String getNote() { return note; }
  public void setNote(String note) { this.note = note; }
  public boolean isImported() { return imported; }
  public void setImported(boolean imported) { this.imported = imported; }
  public LocalDate getPledgedOn() { return pledgedOn; }
  public void setPledgedOn(LocalDate pledgedOn) { this.pledgedOn = pledgedOn; }
  public Long getPledgedBy() { return pledgedBy; }
  public void setPledgedBy(Long pledgedBy) { this.pledgedBy = pledgedBy; }
  public OffsetDateTime getUpdatedAt() { return updatedAt; }
  public void setUpdatedAt(OffsetDateTime updatedAt) { this.updatedAt = updatedAt; }
  public Long getUpdatedBy() { return updatedBy; }
  public void setUpdatedBy(Long updatedBy) { this.updatedBy = updatedBy; }
}
