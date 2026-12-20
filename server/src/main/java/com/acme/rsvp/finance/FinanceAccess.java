package com.acme.rsvp.finance;

import java.util.List;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.acme.rsvp.exception.ForbiddenException;
import com.acme.rsvp.exception.NotFoundException;
import com.acme.rsvp.model.Person;
import com.acme.rsvp.service.ProtectedRoleGuard;

/**
 * Decides who may see or change a department's money records.
 *
 * <p>The URL rule in WebSecurityConfig only lets finance roles and Super Admins reach /api/finance.
 * This class then checks the department: a role for one department opens nothing in another. An
 * Admin has no access at all unless they are also a Super Admin.
 */
@Service
@Transactional(readOnly = true)
public class FinanceAccess {

  public enum Capability {
    /** See the department's records. Either department role gives this. */
    READ,
    /** Record and change pledges (takhmeen). */
    PLEDGE,
    /** Record payments. */
    COLLECT,
    /** Set up years and import. Super Admin only. */
    MANAGE
  }

  static final String CHANGE_PASSWORD_FIRST = "Change your password before opening finance screens.";
  static final String NOT_ALLOWED = "You do not have access to this.";

  private final FinanceDepartmentRepository departments;
  private final ProtectedRoleGuard guard;

  public FinanceAccess(FinanceDepartmentRepository departments, ProtectedRoleGuard guard) {
    this.departments = departments;
    this.guard = guard;
  }

  /** Returns the department, or refuses. */
  public FinanceDepartment require(Person actor, String departmentCode, Capability capability) {
    requireChangedPassword(actor);
    FinanceDepartment d = departments.findByCode(departmentCode)
        .filter(FinanceDepartment::isActive)
        .orElseThrow(() -> new NotFoundException("Department not found"));
    if (!has(actor, d, capability)) {
      throw new ForbiddenException(NOT_ALLOWED);
    }
    return d;
  }

  public boolean has(Person actor, FinanceDepartment d, Capability capability) {
    if (guard.isSuperAdmin(actor)) return true;
    boolean pledge = actor.getRoles().contains(d.getPledgeRole());
    boolean collect = actor.getRoles().contains(d.getCollectRole());
    return switch (capability) {
      case READ -> pledge || collect;
      case PLEDGE -> pledge;
      case COLLECT -> collect;
      case MANAGE -> false;
    };
  }

  /** The departments this person may open. */
  public List<FinanceDepartment> departmentsFor(Person actor) {
    requireChangedPassword(actor);
    return departments.findByActiveTrueOrderByNameAsc().stream()
        .filter(d -> has(actor, d, Capability.READ))
        .toList();
  }

  /**
   * Most accounts still use the default password. One that can see every family's figures must not,
   * so finance stays shut until the holder has set a password of their own.
   */
  private void requireChangedPassword(Person actor) {
    if (actor == null) throw new ForbiddenException(NOT_ALLOWED);
    if (actor.getPasswordChangedAt() == null) throw new ForbiddenException(CHANGE_PASSWORD_FIRST);
  }
}
