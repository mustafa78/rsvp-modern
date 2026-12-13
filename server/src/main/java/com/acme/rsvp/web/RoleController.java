package com.acme.rsvp.web;

import com.acme.rsvp.dto.RoleDtos.*;
import com.acme.rsvp.model.Person;
import com.acme.rsvp.service.RoleService;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/roles")
public class RoleController {

    private final RoleService roleService;

    public RoleController(RoleService roleService) {
        this.roleService = roleService;
    }

    @GetMapping
    public ResponseEntity<List<RoleDto>> listAll(@AuthenticationPrincipal Person actor) {
        return ResponseEntity.ok(roleService.listAll(actor));
    }

    @GetMapping("/active")
    public ResponseEntity<List<RoleDto>> listActive(@AuthenticationPrincipal Person actor) {
        return ResponseEntity.ok(roleService.listActive(actor));
    }

    @GetMapping("/{id}")
    public ResponseEntity<RoleDto> getById(@AuthenticationPrincipal Person actor, @PathVariable Long id) {
        return ResponseEntity.ok(roleService.getById(actor, id));
    }

    @PostMapping
    public ResponseEntity<RoleDto> create(@Valid @RequestBody CreateRoleRequest request) {
        return ResponseEntity.ok(roleService.create(request));
    }

    @PutMapping("/{id}")
    public ResponseEntity<RoleDto> update(@AuthenticationPrincipal Person actor, @PathVariable Long id,
            @Valid @RequestBody UpdateRoleRequest request) {
        return ResponseEntity.ok(roleService.update(actor, id, request));
    }

    @PutMapping("/{id}/activate")
    public ResponseEntity<RoleDto> activate(@AuthenticationPrincipal Person actor, @PathVariable Long id) {
        return ResponseEntity.ok(roleService.activate(actor, id));
    }

    @PutMapping("/{id}/deactivate")
    public ResponseEntity<RoleDto> deactivate(@AuthenticationPrincipal Person actor, @PathVariable Long id) {
        return ResponseEntity.ok(roleService.deactivate(actor, id));
    }
}
