package com.acme.rsvp.finance;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface FinanceContributionTypeRepository extends JpaRepository<FinanceContributionType, Long> {
  List<FinanceContributionType> findByDepartmentIdOrderBySortOrderAscNameAsc(Long departmentId);
}
