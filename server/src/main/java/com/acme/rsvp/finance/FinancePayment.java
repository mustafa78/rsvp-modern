package com.acme.rsvp.finance;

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
 * Money received. Never edited or deleted by hand: a wrong entry is voided with a reason and
 * entered again, so the history always shows what happened.
 */
@Entity
@Table(name = "finance_payments")
public class FinancePayment {
  public enum Kind { TAKHMEEN, ZABIHAT, OTHER }
  public enum Method { CHECK, ZELLE, CASH }

  @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;
  @Column(name = "year_id", nullable = false)
  private Long yearId;
  @Column(name = "person_id")
  private Long personId;
  @Column(name = "payer_name", length = 150)
  private String payerName;
  @Enumerated(EnumType.STRING)
  @Column(nullable = false, length = 20)
  private Kind kind;
  /** Set only when kind is OTHER. */
  @Column(name = "contribution_id")
  private Long contributionId;
  @Column(name = "paid_on", nullable = false)
  private LocalDate paidOn;
  /** Null only for an opening amount imported from the spreadsheet without a payment type. */
  @Enumerated(EnumType.STRING)
  @Column(length = 10)
  private Method method;
  @Column(length = 100)
  private String reference;
  @Column(nullable = false)
  private BigDecimal amount;
  @Column(length = 500)
  private String note;
  @Column(nullable = false)
  private boolean imported;
  @Column(name = "recorded_by")
  private Long recordedBy;
  @Column(name = "created_at", nullable = false)
  private OffsetDateTime createdAt = OffsetDateTime.now();
  @Column(name = "voided_at")
  private OffsetDateTime voidedAt;
  @Column(name = "voided_by")
  private Long voidedBy;
  @Column(name = "void_reason", length = 255)
  private String voidReason;

  public Long getId() { return id; }
  public Long getYearId() { return yearId; }
  public void setYearId(Long yearId) { this.yearId = yearId; }
  public Long getPersonId() { return personId; }
  public void setPersonId(Long personId) { this.personId = personId; }
  public String getPayerName() { return payerName; }
  public void setPayerName(String payerName) { this.payerName = payerName; }
  public Kind getKind() { return kind; }
  public void setKind(Kind kind) { this.kind = kind; }
  public Long getContributionId() { return contributionId; }
  public void setContributionId(Long contributionId) { this.contributionId = contributionId; }
  public LocalDate getPaidOn() { return paidOn; }
  public void setPaidOn(LocalDate paidOn) { this.paidOn = paidOn; }
  public Method getMethod() { return method; }
  public void setMethod(Method method) { this.method = method; }
  public String getReference() { return reference; }
  public void setReference(String reference) { this.reference = reference; }
  public BigDecimal getAmount() { return amount; }
  public void setAmount(BigDecimal amount) { this.amount = amount; }
  public String getNote() { return note; }
  public void setNote(String note) { this.note = note; }
  public boolean isImported() { return imported; }
  public void setImported(boolean imported) { this.imported = imported; }
  public Long getRecordedBy() { return recordedBy; }
  public void setRecordedBy(Long recordedBy) { this.recordedBy = recordedBy; }
  public OffsetDateTime getCreatedAt() { return createdAt; }
  public OffsetDateTime getVoidedAt() { return voidedAt; }
  public void setVoidedAt(OffsetDateTime voidedAt) { this.voidedAt = voidedAt; }
  public Long getVoidedBy() { return voidedBy; }
  public void setVoidedBy(Long voidedBy) { this.voidedBy = voidedBy; }
  public String getVoidReason() { return voidReason; }
  public void setVoidReason(String voidReason) { this.voidReason = voidReason; }
  public boolean isVoided() { return voidedAt != null; }
}
