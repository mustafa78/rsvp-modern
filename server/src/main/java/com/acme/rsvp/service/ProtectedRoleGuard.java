package com.acme.rsvp.service;

import java.util.HashSet;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.acme.rsvp.exception.ForbiddenException;
import com.acme.rsvp.model.Person;
import com.acme.rsvp.model.Role;
import com.acme.rsvp.repository.RoleRepository;

/**
 * Keeps protected roles, and the accounts that hold them, out of an Admin's reach.
 *
 * <p>Without this an Admin could give themselves a finance role, or change a treasurer's email and
 * reset their password. Only a Super Admin may touch a protected role or a protected account.
 *
 * <p>A grant-restricted role (the Shopping Coordinator) is narrower: only a Super Admin may give,
 * remove or edit it, but holding it does not lock the account and Admins still see it.
 */
@Service
@Transactional(readOnly = true)
public class ProtectedRoleGuard {

  public static final String SUPER_ADMIN = "SUPER_ADMIN";

  private final RoleRepository roles;

  public ProtectedRoleGuard(RoleRepository roles) {
    this.roles = roles;
  }

  public boolean isSuperAdmin(Person actor) {
    return actor != null && actor.getRoles().contains(SUPER_ADMIN);
  }

  public Set<String> protectedRoleNames() {
    return roles.findByProtectedRoleTrue().stream().map(Role::getName).collect(Collectors.toSet());
  }

  /** Roles only a Super Admin may give or remove: the protected and the grant-restricted ones. */
  public Set<String> superAdminGrantedRoleNames() {
    return roles.findByProtectedRoleTrueOrGrantRestrictedTrue().stream().map(Role::getName)
        .collect(Collectors.toSet());
  }

  /**
   * Role names the actor must not be shown: protected roles they do not hold themselves. Empty for
   * a Super Admin. An Admin still sees ADMIN, because they hold it.
   */
  public Set<String> hiddenRoleNames(Person actor) {
    if (isSuperAdmin(actor)) return Set.of();
    Set<String> hidden = new HashSet<>(protectedRoleNames());
    if (actor != null) hidden.removeAll(actor.getRoles());
    return hidden;
  }

  /** Refuses unless the actor is a Super Admin, when the target holds any protected role. */
  public void checkCanChangeAccount(Person actor, Person target) {
    if (isSuperAdmin(actor)) return;
    Set<String> held = new HashSet<>(target.getRoles());
    held.retainAll(protectedRoleNames());
    if (!held.isEmpty()) {
      throw new ForbiddenException("Only the Super Admin can change this account.");
    }
  }

  /**
   * Refuses unless the actor is a Super Admin, when a protected or grant-restricted role is being
   * added or removed. A role kept as it was is not a change.
   */
  public void checkRoleChange(Person actor, Set<String> before, Set<String> after) {
    if (isSuperAdmin(actor)) return;
    Set<String> changed = new TreeSet<>(after);
    changed.removeAll(before);
    Set<String> removed = new HashSet<>(before);
    removed.removeAll(after);
    changed.addAll(removed);
    changed.retainAll(superAdminGrantedRoleNames());
    if (!changed.isEmpty()) {
      throw new ForbiddenException(
          "Only the Super Admin can give or remove these roles: " + String.join(", ", changed) + ".");
    }
  }

  /** Refuses unless the actor is a Super Admin, when the role itself is protected or grant-restricted. */
  public void checkCanEditRole(Person actor, Role role) {
    if ((role.isProtectedRole() || role.isGrantRestricted()) && !isSuperAdmin(actor)) {
      throw new ForbiddenException("Only the Super Admin can change the " + role.getName() + " role.");
    }
  }
}
