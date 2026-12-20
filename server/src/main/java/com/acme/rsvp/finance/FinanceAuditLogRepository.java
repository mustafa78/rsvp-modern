package com.acme.rsvp.finance;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface FinanceAuditLogRepository extends JpaRepository<FinanceAuditLog, Long> {
  List<FinanceAuditLog> findTop200ByDepartmentIdOrderByAtDescIdDesc(Long departmentId);
}
