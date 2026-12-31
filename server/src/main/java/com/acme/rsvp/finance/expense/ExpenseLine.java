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

/** One part of an expense, charged to one fund, with its own status. */
@Entity
@Table(name = "finance_expense_lines")
public class ExpenseLine {
  /** RECEIPT: part of a shopper's receipt. CHARGE: entered by a secretary, with no receipt (stage 2). */
  public enum Source { RECEIPT, CHARGE }

  /**
   * WAITING for the treasurer; APPROVED and owed to the payee; SENT_BACK to the shopper to fix;
   * PAID by a payout; SETTLED: approved with nothing to repay (a contribution, or paid from the fund);
   * DECLINED: the treasurer did not approve it, so it is owed to nobody and counts in no year.
   */
  public enum Status { WAITING, APPROVED, SENT_BACK, PAID, SETTLED, DECLINED }

  @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;
  @Column(name = "department_id", nullable = false)
  private Long departmentId;
  @Column(name = "receipt_id")
  private Long receiptId;
  @Enumerated(EnumType.STRING)
  @Column(nullable = false, length = 10)
  private Source source;
  @Column(name = "event_id")
  private Long eventId;
  @Column(name = "category_id", nullable = false)
  private Long categoryId;
  @Column(length = 200)
  private String description;
  @Column(nullable = false)
  private BigDecimal amount;
  @Enumerated(EnumType.STRING)
  @Column(nullable = false, length = 10)
  private Status status = Status.WAITING;
  /** Who is owed this amount. */
  @Column(name = "payee_person_id")
  private Long payeePersonId;
  /** The fund's year the expense counts in; set on approval. */
  @Column(name = "year_id")
  private Long yearId;
  /** The event's date, or the purchase date when there is no event. */
  @Column(name = "expense_date", nullable = false)
  private LocalDate expenseDate;
  @Column(name = "sent_back_reason", length = 300)
  private String sentBackReason;
  @Column(name = "declined_reason", length = 300)
  private String declinedReason;
  @Column(name = "reviewed_by")
  private Long reviewedBy;
  @Column(name = "reviewed_at")
  private OffsetDateTime reviewedAt;
  @Column(name = "payout_id")
  private Long payoutId;
  @Column(name = "created_at", nullable = false)
  private OffsetDateTime createdAt = OffsetDateTime.now();
  @Column(name = "updated_at", nullable = false)
  private OffsetDateTime updatedAt = OffsetDateTime.now();

  public Long getId() { return id; }
  public Long getDepartmentId() { return departmentId; }
  public void setDepartmentId(Long departmentId) { this.departmentId = departmentId; }
  public Long getReceiptId() { return receiptId; }
  public void setReceiptId(Long receiptId) { this.receiptId = receiptId; }
  public Source getSource() { return source; }
  public void setSource(Source source) { this.source = source; }
  public Long getEventId() { return eventId; }
  public void setEventId(Long eventId) { this.eventId = eventId; }
  public Long getCategoryId() { return categoryId; }
  public void setCategoryId(Long categoryId) { this.categoryId = categoryId; }
  public String getDescription() { return description; }
  public void setDescription(String description) { this.description = description; }
  public BigDecimal getAmount() { return amount; }
  public void setAmount(BigDecimal amount) { this.amount = amount; }
  public Status getStatus() { return status; }
  public void setStatus(Status status) { this.status = status; }
  public Long getPayeePersonId() { return payeePersonId; }
  public void setPayeePersonId(Long payeePersonId) { this.payeePersonId = payeePersonId; }
  public Long getYearId() { return yearId; }
  public void setYearId(Long yearId) { this.yearId = yearId; }
  public LocalDate getExpenseDate() { return expenseDate; }
  public void setExpenseDate(LocalDate expenseDate) { this.expenseDate = expenseDate; }
  public String getSentBackReason() { return sentBackReason; }
  public void setSentBackReason(String sentBackReason) { this.sentBackReason = sentBackReason; }
  public String getDeclinedReason() { return declinedReason; }
  public void setDeclinedReason(String declinedReason) { this.declinedReason = declinedReason; }
  public Long getReviewedBy() { return reviewedBy; }
  public void setReviewedBy(Long reviewedBy) { this.reviewedBy = reviewedBy; }
  public OffsetDateTime getReviewedAt() { return reviewedAt; }
  public void setReviewedAt(OffsetDateTime reviewedAt) { this.reviewedAt = reviewedAt; }
  public Long getPayoutId() { return payoutId; }
  public void setPayoutId(Long payoutId) { this.payoutId = payoutId; }
  public OffsetDateTime getCreatedAt() { return createdAt; }
  public OffsetDateTime getUpdatedAt() { return updatedAt; }
  public void setUpdatedAt(OffsetDateTime updatedAt) { this.updatedAt = updatedAt; }
}
