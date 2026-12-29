package com.acme.rsvp.finance.expense;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * A shop receipt someone submitted. Its total is split into expense lines, one or more per fund;
 * each line carries its own status. Its photos or PDFs are ReceiptFiles.
 */
@Entity
@Table(name = "finance_receipts")
public class Receipt {
  @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;
  @Column(name = "submitted_by", nullable = false)
  private Long submittedBy;
  /** The store picked from the list, if any. */
  @Column(name = "store_id")
  private Long storeId;
  /** Copied from the store when one was picked, otherwise typed by the shopper. */
  @Column(name = "store_name", nullable = false, length = 100)
  private String storeName;
  @Column(name = "purchased_on", nullable = false)
  private LocalDate purchasedOn;
  @Column(nullable = false)
  private BigDecimal total;
  @Column(length = 500)
  private String note;
  /** The shopper gives this as a contribution: approved lines are SETTLED, never repaid. */
  @Column(name = "no_repayment", nullable = false)
  private boolean noRepayment;
  /** Paid directly from the fund, recorded by the treasurer: nothing to repay. */
  @Column(name = "fund_paid", nullable = false)
  private boolean fundPaid;
  /** Why the receipt has no photo or PDF. Null whenever it has one. */
  @Column(name = "no_file_reason", length = 300)
  private String noFileReason;
  /** What the shopper claimed, as JSON, kept from the first time a treasurer changed the split. */
  @Column(name = "shopper_claim", columnDefinition = "text")
  private String shopperClaim;
  @Column(name = "created_at", nullable = false)
  private OffsetDateTime createdAt = OffsetDateTime.now();
  @Column(name = "updated_at", nullable = false)
  private OffsetDateTime updatedAt = OffsetDateTime.now();

  public Long getId() { return id; }
  public Long getSubmittedBy() { return submittedBy; }
  public void setSubmittedBy(Long submittedBy) { this.submittedBy = submittedBy; }
  public Long getStoreId() { return storeId; }
  public void setStoreId(Long storeId) { this.storeId = storeId; }
  public String getStoreName() { return storeName; }
  public void setStoreName(String storeName) { this.storeName = storeName; }
  public LocalDate getPurchasedOn() { return purchasedOn; }
  public void setPurchasedOn(LocalDate purchasedOn) { this.purchasedOn = purchasedOn; }
  public BigDecimal getTotal() { return total; }
  public void setTotal(BigDecimal total) { this.total = total; }
  public String getNote() { return note; }
  public void setNote(String note) { this.note = note; }
  public boolean isNoRepayment() { return noRepayment; }
  public void setNoRepayment(boolean noRepayment) { this.noRepayment = noRepayment; }
  public boolean isFundPaid() { return fundPaid; }
  public void setFundPaid(boolean fundPaid) { this.fundPaid = fundPaid; }
  public String getNoFileReason() { return noFileReason; }
  public void setNoFileReason(String noFileReason) { this.noFileReason = noFileReason; }
  public String getShopperClaim() { return shopperClaim; }
  public void setShopperClaim(String shopperClaim) { this.shopperClaim = shopperClaim; }
  public OffsetDateTime getCreatedAt() { return createdAt; }
  public OffsetDateTime getUpdatedAt() { return updatedAt; }
  public void setUpdatedAt(OffsetDateTime updatedAt) { this.updatedAt = updatedAt; }
}
