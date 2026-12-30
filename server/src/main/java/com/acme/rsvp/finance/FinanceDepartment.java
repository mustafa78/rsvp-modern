package com.acme.rsvp.finance;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

/**
 * A fund that keeps its own money records (FMB and Niyaz today; Sabeel, Qardan later).
 *
 * <p>Each role column names who may do what in this fund. A fund without a pledge role keeps no
 * income records, only expenses.
 */
@Entity
@Table(name = "finance_departments")
public class FinanceDepartment {
  @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;
  @Column(nullable = false, unique = true, length = 30)
  private String code;
  @Column(nullable = false, length = 100)
  private String name;
  @ManyToOne(fetch = FetchType.LAZY, optional = false)
  @JoinColumn(name = "umoor_id")
  private FinanceUmoor umoor;
  /** May record pledges (takhmeen). Null when the fund keeps no income records. */
  @Column(name = "pledge_role", length = 50)
  private String pledgeRole;
  /** May record payments, and review and repay expenses. */
  @Column(name = "collect_role", nullable = false, length = 50)
  private String collectRole;
  /** May record and view expenses, never income. */
  @Column(name = "secretary_role", length = 50)
  private String secretaryRole;
  /** May only view expenses. */
  @Column(name = "viewer_role", length = 50)
  private String viewerRole;
  @Column(nullable = false)
  private boolean active = true;
  /** How families should pay, as shown in reminder emails. */
  /** Where a copy of every payment record is emailed. Null: no copy. */
  @Column(name = "records_email", length = 255)
  private String recordsEmail;
  @Column(name = "payment_instructions", length = 1000)
  private String paymentInstructions;

  public Long getId() { return id; }
  public String getCode() { return code; }
  public void setCode(String code) { this.code = code; }
  public String getName() { return name; }
  public void setName(String name) { this.name = name; }
  public FinanceUmoor getUmoor() { return umoor; }
  public void setUmoor(FinanceUmoor umoor) { this.umoor = umoor; }
  public String getPledgeRole() { return pledgeRole; }
  public void setPledgeRole(String pledgeRole) { this.pledgeRole = pledgeRole; }
  public String getCollectRole() { return collectRole; }
  public void setCollectRole(String collectRole) { this.collectRole = collectRole; }
  public String getSecretaryRole() { return secretaryRole; }
  public void setSecretaryRole(String secretaryRole) { this.secretaryRole = secretaryRole; }
  public String getViewerRole() { return viewerRole; }
  public void setViewerRole(String viewerRole) { this.viewerRole = viewerRole; }
  /** Whether the fund keeps income records (pledges and collection). */
  public boolean hasIncome() { return pledgeRole != null; }
  public boolean isActive() { return active; }
  public void setActive(boolean active) { this.active = active; }
  public String getPaymentInstructions() { return paymentInstructions; }
  public void setPaymentInstructions(String paymentInstructions) { this.paymentInstructions = paymentInstructions; }
  public String getRecordsEmail() { return recordsEmail; }
  public void setRecordsEmail(String recordsEmail) { this.recordsEmail = recordsEmail; }
}
