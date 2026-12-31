package com.acme.rsvp.finance.expense;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * Money a fund paid back to one person, covering one or more approved expense lines. Never edited
 * or deleted by hand: a wrong payout is voided with a reason and its lines are owed again.
 */
@Entity
@Table(name = "finance_payouts")
public class Payout {
  public enum Method { CHECK, ZELLE, CASH }

  @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;
  @Column(name = "department_id", nullable = false)
  private Long departmentId;
  @Column(name = "payee_person_id", nullable = false)
  private Long payeePersonId;
  @Column(name = "paid_on", nullable = false)
  private LocalDate paidOn;
  @Enumerated(EnumType.STRING)
  @Column(nullable = false, length = 10)
  private Method method;
  @Column(length = 100)
  private String reference;
  @Column(nullable = false)
  private BigDecimal amount;
  @Column(name = "recorded_by")
  private Long recordedBy;
  @Column(name = "created_at", nullable = false)
  private OffsetDateTime createdAt = OffsetDateTime.now();
  @Column(name = "voided_at")
  private OffsetDateTime voidedAt;
  @Column(name = "voided_by")
  private Long voidedBy;
  @Column(name = "void_reason", length = 300)
  private String voidReason;
  /** When this payment's record was last emailed; null when it has not been. */
  @Column(name = "record_emailed_at")
  private OffsetDateTime recordEmailedAt;

  public Long getId() { return id; }
  public Long getDepartmentId() { return departmentId; }
  public void setDepartmentId(Long departmentId) { this.departmentId = departmentId; }
  public Long getPayeePersonId() { return payeePersonId; }
  public void setPayeePersonId(Long payeePersonId) { this.payeePersonId = payeePersonId; }
  public LocalDate getPaidOn() { return paidOn; }
  public void setPaidOn(LocalDate paidOn) { this.paidOn = paidOn; }
  public Method getMethod() { return method; }
  public void setMethod(Method method) { this.method = method; }
  public String getReference() { return reference; }
  public void setReference(String reference) { this.reference = reference; }
  public BigDecimal getAmount() { return amount; }
  public void setAmount(BigDecimal amount) { this.amount = amount; }
  public Long getRecordedBy() { return recordedBy; }
  public void setRecordedBy(Long recordedBy) { this.recordedBy = recordedBy; }
  public OffsetDateTime getCreatedAt() { return createdAt; }
  public OffsetDateTime getVoidedAt() { return voidedAt; }
  public void setVoidedAt(OffsetDateTime voidedAt) { this.voidedAt = voidedAt; }
  public Long getVoidedBy() { return voidedBy; }
  public void setVoidedBy(Long voidedBy) { this.voidedBy = voidedBy; }
  public String getVoidReason() { return voidReason; }
  public void setVoidReason(String voidReason) { this.voidReason = voidReason; }
  public OffsetDateTime getRecordEmailedAt() { return recordEmailedAt; }
  public void setRecordEmailedAt(OffsetDateTime recordEmailedAt) { this.recordEmailedAt = recordEmailedAt; }
  public boolean isVoided() { return voidedAt != null; }
}
