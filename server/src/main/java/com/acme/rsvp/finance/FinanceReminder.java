package com.acme.rsvp.finance;

import java.math.BigDecimal;
import java.time.OffsetDateTime;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** One balance-due email that was sent to a family. */
@Entity
@Table(name = "finance_reminders")
public class FinanceReminder {
  @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;
  @Column(name = "year_id", nullable = false)
  private Long yearId;
  @Column(name = "person_id", nullable = false)
  private Long personId;
  @Column(nullable = false)
  private BigDecimal balance;
  @Column(name = "sent_at", nullable = false)
  private OffsetDateTime sentAt = OffsetDateTime.now();
  @Column(name = "sent_by")
  private Long sentBy;

  protected FinanceReminder() {}

  public FinanceReminder(Long yearId, Long personId, BigDecimal balance, Long sentBy) {
    this.yearId = yearId;
    this.personId = personId;
    this.balance = balance;
    this.sentBy = sentBy;
  }

  public Long getPersonId() { return personId; }
  public BigDecimal getBalance() { return balance; }
  public OffsetDateTime getSentAt() { return sentAt; }
}
