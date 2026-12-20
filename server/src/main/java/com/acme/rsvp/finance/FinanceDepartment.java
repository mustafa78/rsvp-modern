package com.acme.rsvp.finance;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** A body that keeps its own money records (FMB today; Sabeel, Niyaz, Qardan later). */
@Entity
@Table(name = "finance_departments")
public class FinanceDepartment {
  @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;
  @Column(nullable = false, unique = true, length = 30)
  private String code;
  @Column(nullable = false, length = 100)
  private String name;
  @Column(name = "pledge_role", nullable = false, length = 50)
  private String pledgeRole;
  @Column(name = "collect_role", nullable = false, length = 50)
  private String collectRole;
  @Column(nullable = false)
  private boolean active = true;
  /** How families should pay, as shown in reminder emails. */
  @Column(name = "payment_instructions", length = 1000)
  private String paymentInstructions;

  public Long getId() { return id; }
  public String getCode() { return code; }
  public void setCode(String code) { this.code = code; }
  public String getName() { return name; }
  public void setName(String name) { this.name = name; }
  public String getPledgeRole() { return pledgeRole; }
  public void setPledgeRole(String pledgeRole) { this.pledgeRole = pledgeRole; }
  public String getCollectRole() { return collectRole; }
  public void setCollectRole(String collectRole) { this.collectRole = collectRole; }
  public boolean isActive() { return active; }
  public void setActive(boolean active) { this.active = active; }
  public String getPaymentInstructions() { return paymentInstructions; }
  public void setPaymentInstructions(String paymentInstructions) { this.paymentInstructions = paymentInstructions; }
}
