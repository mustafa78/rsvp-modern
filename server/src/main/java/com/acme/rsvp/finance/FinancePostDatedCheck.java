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
 * A post-dated check a family has handed over. While it is HELD it is not money received. Marking
 * it deposited creates the payment. It is never deleted: it is cancelled or marked returned.
 */
@Entity
@Table(name = "finance_post_dated_checks")
public class FinancePostDatedCheck {
  public enum Status { HELD, DEPOSITED, RETURNED, CANCELLED }

  @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;
  @Column(name = "year_id", nullable = false)
  private Long yearId;
  @Column(name = "person_id", nullable = false)
  private Long personId;
  @Enumerated(EnumType.STRING)
  @Column(nullable = false, length = 20)
  private FinancePayment.Kind kind;
  /** Set only when kind is OTHER. */
  @Column(name = "contribution_id")
  private Long contributionId;
  @Column(name = "check_date", nullable = false)
  private LocalDate checkDate;
  @Column(name = "check_number", length = 50)
  private String checkNumber;
  @Column(nullable = false)
  private BigDecimal amount;
  @Column(length = 500)
  private String note;
  @Enumerated(EnumType.STRING)
  @Column(nullable = false, length = 12)
  private Status status = Status.HELD;
  @Column(name = "payment_id")
  private Long paymentId;
  @Column(name = "deposited_on")
  private LocalDate depositedOn;
  @Column(name = "closed_at")
  private OffsetDateTime closedAt;
  @Column(name = "closed_by")
  private Long closedBy;
  @Column(name = "close_reason", length = 255)
  private String closeReason;
  @Column(name = "recorded_by")
  private Long recordedBy;
  @Column(name = "created_at", nullable = false)
  private OffsetDateTime createdAt = OffsetDateTime.now();

  public Long getId() { return id; }
  public Long getYearId() { return yearId; }
  public void setYearId(Long yearId) { this.yearId = yearId; }
  public Long getPersonId() { return personId; }
  public void setPersonId(Long personId) { this.personId = personId; }
  public FinancePayment.Kind getKind() { return kind; }
  public void setKind(FinancePayment.Kind kind) { this.kind = kind; }
  public Long getContributionId() { return contributionId; }
  public void setContributionId(Long contributionId) { this.contributionId = contributionId; }
  public LocalDate getCheckDate() { return checkDate; }
  public void setCheckDate(LocalDate checkDate) { this.checkDate = checkDate; }
  public String getCheckNumber() { return checkNumber; }
  public void setCheckNumber(String checkNumber) { this.checkNumber = checkNumber; }
  public BigDecimal getAmount() { return amount; }
  public void setAmount(BigDecimal amount) { this.amount = amount; }
  public String getNote() { return note; }
  public void setNote(String note) { this.note = note; }
  public Status getStatus() { return status; }
  public void setStatus(Status status) { this.status = status; }
  public Long getPaymentId() { return paymentId; }
  public void setPaymentId(Long paymentId) { this.paymentId = paymentId; }
  public LocalDate getDepositedOn() { return depositedOn; }
  public void setDepositedOn(LocalDate depositedOn) { this.depositedOn = depositedOn; }
  public OffsetDateTime getClosedAt() { return closedAt; }
  public void setClosedAt(OffsetDateTime closedAt) { this.closedAt = closedAt; }
  public Long getClosedBy() { return closedBy; }
  public void setClosedBy(Long closedBy) { this.closedBy = closedBy; }
  public String getCloseReason() { return closeReason; }
  public void setCloseReason(String closeReason) { this.closeReason = closeReason; }
  public Long getRecordedBy() { return recordedBy; }
  public void setRecordedBy(Long recordedBy) { this.recordedBy = recordedBy; }
  public OffsetDateTime getCreatedAt() { return createdAt; }
  public boolean isHeld() { return status == Status.HELD; }
}
