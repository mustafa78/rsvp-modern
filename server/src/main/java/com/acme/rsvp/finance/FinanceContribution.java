package com.acme.rsvp.finance;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** A one-off commitment that is not takhmeen: a Fateha thaali sponsorship or an FMB hoob. */
@Entity
@Table(name = "finance_contributions")
public class FinanceContribution {
  @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;
  @Column(name = "year_id", nullable = false)
  private Long yearId;
  @Column(name = "type_id", nullable = false)
  private Long typeId;
  /** The family, when the giver is in the app. */
  @Column(name = "person_id")
  private Long personId;
  /** The giver's name, when they are not in the app. */
  @Column(name = "payer_name", length = 150)
  private String payerName;
  @Column(name = "for_date", nullable = false)
  private LocalDate forDate;
  @Column(nullable = false)
  private BigDecimal amount;
  @Column(length = 500)
  private String note;
  @Column(name = "recorded_by")
  private Long recordedBy;
  @Column(name = "created_at", nullable = false)
  private OffsetDateTime createdAt = OffsetDateTime.now();
  @Column(name = "updated_at", nullable = false)
  private OffsetDateTime updatedAt = OffsetDateTime.now();

  public Long getId() { return id; }
  public Long getYearId() { return yearId; }
  public void setYearId(Long yearId) { this.yearId = yearId; }
  public Long getTypeId() { return typeId; }
  public void setTypeId(Long typeId) { this.typeId = typeId; }
  public Long getPersonId() { return personId; }
  public void setPersonId(Long personId) { this.personId = personId; }
  public String getPayerName() { return payerName; }
  public void setPayerName(String payerName) { this.payerName = payerName; }
  public LocalDate getForDate() { return forDate; }
  public void setForDate(LocalDate forDate) { this.forDate = forDate; }
  public BigDecimal getAmount() { return amount; }
  public void setAmount(BigDecimal amount) { this.amount = amount; }
  public String getNote() { return note; }
  public void setNote(String note) { this.note = note; }
  public void setRecordedBy(Long recordedBy) { this.recordedBy = recordedBy; }
  public void setUpdatedAt(OffsetDateTime updatedAt) { this.updatedAt = updatedAt; }
}
