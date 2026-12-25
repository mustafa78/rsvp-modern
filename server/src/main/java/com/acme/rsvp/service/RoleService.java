package com.acme.rsvp.service;

import com.acme.rsvp.dto.RoleDtos.*;
import com.acme.rsvp.model.Person;
import com.acme.rsvp.model.Role;
import com.acme.rsvp.repository.RoleRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Set;

@Service
@Transactional
public class RoleService {

    private final RoleRepository roleRepository;
    private final ProtectedRoleGuard guard;

    public RoleService(RoleRepository roleRepository, ProtectedRoleGuard guard) {
        this.roleRepository = roleRepository;
        this.guard = guard;
    }

    /* ======================= Queries ======================= */

    @Transactional(readOnly = true)
    public List<RoleDto> listAll(Person actor) {
        Set<String> hidden = guard.hiddenRoleNames(actor);
        return roleRepository.findAllByOrderByNameAsc().stream()
                .filter(r -> !hidden.contains(r.getName()))
                .map(this::toDto)
                .toList();
    }

    @Transactional(readOnly = true)
    public List<RoleDto> listActive(Person actor) {
        Set<String> hidden = guard.hiddenRoleNames(actor);
        return roleRepository.findByActiveTrue().stream()
                .filter(r -> !hidden.contains(r.getName()))
                .map(this::toDto)
                .toList();
    }

    @Transactional(readOnly = true)
    public RoleDto getById(Person actor, Long id) {
        // A role the actor may not see answers exactly as a role that does not exist.
        Set<String> hidden = guard.hiddenRoleNames(actor);
        return roleRepository.findById(id)
                .filter(r -> !hidden.contains(r.getName()))
                .map(this::toDto)
                .orElseThrow(() -> new IllegalArgumentException("Role not found: " + id));
    }

    @Transactional(readOnly = true)
    public RoleDto getByName(String name) {
        return roleRepository.findByName(name)
                .map(this::toDto)
                .orElseThrow(() -> new IllegalArgumentException("Role not found: " + name));
    }

    /* ======================= Commands ======================= */

    public RoleDto create(CreateRoleRequest req) {
        // Normalize role name to uppercase
        String normalizedName = req.name().toUpperCase().replace(" ", "_");

        if (roleRepository.existsByName(normalizedName)) {
            throw new IllegalArgumentException("Role already exists: " + normalizedName);
        }

        Role role = new Role();
        role.setName(normalizedName);
        role.setDescription(req.description());
        role.setActive(true);

        roleRepository.save(role);
        return toDto(role);
    }

    public RoleDto update(Person actor, Long id, UpdateRoleRequest req) {
        Role role = roleRepository.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Role not found: " + id));
        guard.checkCanEditRole(actor, role);
        if (role.isProtectedRole() && Boolean.FALSE.equals(req.active())) {
            throw new IllegalArgumentException("Cannot deactivate protected role: " + role.getName());
        }

        if (req.description() != null) {
            role.setDescription(req.description());
        }

        if (req.active() != null) {
            role.setActive(req.active());
        }

        roleRepository.save(role);
        return toDto(role);
    }

    public RoleDto activate(Person actor, Long id) {
        Role role = roleRepository.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Role not found: " + id));
        guard.checkCanEditRole(actor, role);

        role.setActive(true);
        roleRepository.save(role);
        return toDto(role);
    }

    public RoleDto deactivate(Person actor, Long id) {
        Role role = roleRepository.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Role not found: " + id));
        guard.checkCanEditRole(actor, role);

        // Prevent deactivating core roles and protected roles
        if (isSystemRole(role.getName()) || role.isProtectedRole()) {
            throw new IllegalArgumentException("Cannot deactivate system role: " + role.getName());
        }

        role.setActive(false);
        roleRepository.save(role);
        return toDto(role);
    }

    /* ======================= Helpers ======================= */

    private boolean isSystemRole(String name) {
        return "USER".equals(name) || "SUPER_USER".equals(name) || "ADMIN".equals(name);
    }

    private RoleDto toDto(Role role) {
        return new RoleDto(
                role.getId(),
                role.getName(),
                role.getDescription(),
                role.isActive(),
                role.isProtectedRole(),
                role.isGrantRestricted(),
                role.getCreatedAt(),
                role.getUpdatedAt()
        );
    }
}
