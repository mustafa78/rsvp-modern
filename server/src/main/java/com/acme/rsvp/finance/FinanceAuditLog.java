package com.acme.rsvp.finance;

import java.time.OffsetDateTime;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** One line of the append-only record of finance changes. */
@Entity
@Table(name = "finance_audit_log")
public class FinanceAuditLog {
  @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;
  @Column(name = "department_id", nullable = false)
  private Long departmentId;
  @Column(nullable = false, length = 20)
  private String entity;
  @Column(name = "entity_id")
  private Long entityId;
  @Column(nullable = false, length = 20)
  private String action;
  @Column(name = "before_json", columnDefinition = "text")
  private String beforeJson;
  @Column(name = "after_json", columnDefinition = "text")
  private String afterJson;
  @Column(name = "actor_id")
  private Long actorId;
  @Column(nullable = false)
  private OffsetDateTime at = OffsetDateTime.now();

  protected FinanceAuditLog() {}

  public FinanceAuditLog(Long departmentId, String entity, Long entityId, String action,
      String beforeJson, String afterJson, Long actorId) {
    this.departmentId = departmentId;
    this.entity = entity;
    this.entityId = entityId;
    this.action = action;
    this.beforeJson = beforeJson;
    this.afterJson = afterJson;
    this.actorId = actorId;
  }

  public Long getId() { return id; }
  public Long getDepartmentId() { return departmentId; }
  public String getEntity() { return entity; }
  public Long getEntityId() { return entityId; }
  public String getAction() { return action; }
  public String getBeforeJson() { return beforeJson; }
  public String getAfterJson() { return afterJson; }
  public Long getActorId() { return actorId; }
  public OffsetDateTime getAt() { return at; }
}
