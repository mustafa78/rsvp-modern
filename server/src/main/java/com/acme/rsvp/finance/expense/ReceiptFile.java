package com.acme.rsvp.finance.expense;

import java.time.OffsetDateTime;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** A photo or PDF of a receipt. The bytes live on disk under storageKey, not in the database. */
@Entity
@Table(name = "finance_receipt_files")
public class ReceiptFile {
  @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;
  @Column(name = "receipt_id", nullable = false)
  private Long receiptId;
  @Column(name = "storage_key", nullable = false, unique = true, length = 100)
  private String storageKey;
  @Column(name = "content_type", nullable = false, length = 50)
  private String contentType;
  @Column(name = "size_bytes", nullable = false)
  private long sizeBytes;
  @Column(name = "original_name", length = 200)
  private String originalName;
  @Column(name = "created_at", nullable = false)
  private OffsetDateTime createdAt = OffsetDateTime.now();

  public Long getId() { return id; }
  public Long getReceiptId() { return receiptId; }
  public void setReceiptId(Long receiptId) { this.receiptId = receiptId; }
  public String getStorageKey() { return storageKey; }
  public void setStorageKey(String storageKey) { this.storageKey = storageKey; }
  public String getContentType() { return contentType; }
  public void setContentType(String contentType) { this.contentType = contentType; }
  public long getSizeBytes() { return sizeBytes; }
  public void setSizeBytes(long sizeBytes) { this.sizeBytes = sizeBytes; }
  public String getOriginalName() { return originalName; }
  public void setOriginalName(String originalName) { this.originalName = originalName; }
  public OffsetDateTime getCreatedAt() { return createdAt; }
}
