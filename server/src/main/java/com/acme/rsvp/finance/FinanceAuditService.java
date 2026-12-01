package com.acme.rsvp.finance;

import org.springframework.stereotype.Service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import com.acme.rsvp.model.Person;

/** Writes the audit trail. Called inside the transaction that makes the change. */
@Service
public class FinanceAuditService {

  private final FinanceAuditLogRepository logs;
  private final ObjectMapper json;

  public FinanceAuditService(FinanceAuditLogRepository logs, ObjectMapper json) {
    this.logs = logs;
    this.json = json;
  }

  public void record(FinanceDepartment department, String entity, Long entityId, String action,
      Object before, Object after, Person actor) {
    logs.save(new FinanceAuditLog(department.getId(), entity, entityId, action,
        write(before), write(after), actor == null ? null : actor.getId()));
  }

  private String write(Object value) {
    if (value == null) return null;
    try {
      return json.writeValueAsString(value);
    } catch (JsonProcessingException e) {
      return String.valueOf(value);
    }
  }
}
