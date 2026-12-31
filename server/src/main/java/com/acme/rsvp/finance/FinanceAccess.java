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
    /** See the department's income records. The pledge or the collect role gives this. */
    READ,
    /** Record and change pledges (takhmeen). */
    PLEDGE,
    /** Record payments. */
    COLLECT,
    /** Set up years and import. Super Admin only. */
    MANAGE,
    /** See the fund's expenses. The pledge, collect, secretary or viewer role gives this. */
    EXPENSE_READ,
    /** Review expenses, repay them, and record expenses paid from the fund. The collect role. */
    EXPENSE_REVIEW,
    /** Record charges against the fund. The secretary role. */
    EXPENSE_CHARGE,
    /** Set up the fund's expense categories. The collect or secretary role. */
    EXPENSE_SETUP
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
    // A fund with no income (no pledge role, such as Niyaz) has no income records to read or add to.
    boolean income = capability == Capability.READ || capability == Capability.PLEDGE
        || capability == Capability.COLLECT;
    if (income && !d.hasIncome()) return false;
    boolean pledge = holds(actor, d.getPledgeRole());
    boolean collect = holds(actor, d.getCollectRole());
    boolean secretary = holds(actor, d.getSecretaryRole());
    boolean viewer = holds(actor, d.getViewerRole());
    return switch (capability) {
      case READ -> pledge || collect;
      case PLEDGE -> pledge;
      case COLLECT -> collect;
      case MANAGE -> false;
      case EXPENSE_READ -> pledge || collect || secretary || viewer;
      case EXPENSE_REVIEW -> collect;
      case EXPENSE_CHARGE -> secretary;
      case EXPENSE_SETUP -> collect || secretary;
    };
  }

  /** The departments this person may open: those where they see income or expenses. */
  public List<FinanceDepartment> departmentsFor(Person actor) {
    requireChangedPassword(actor);
    return departments.findByActiveTrueOrderByNameAsc().stream()
        .filter(d -> has(actor, d, Capability.READ) || has(actor, d, Capability.EXPENSE_READ))
        .toList();
  }

  /** A role column may be null (a fund with no secretary, or no income); nobody holds a null role. */
  private static boolean holds(Person actor, String role) {
    return role != null && actor.getRoles().contains(role);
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
