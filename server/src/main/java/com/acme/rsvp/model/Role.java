package com.acme.rsvp.model;

import jakarta.persistence.*;

@Entity
@Table(name = "roles")
public class Role extends Auditable {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "name", nullable = false, unique = true, length = 50)
    private String name;

    @Column(name = "description", length = 255)
    private String description;

    @Column(name = "active", nullable = false)
    private boolean active = true;

    /** Only a Super Admin may give, remove or edit a protected role. */
    @Column(name = "protected_role", nullable = false)
    private boolean protectedRole = false;

    /**
     * Only a Super Admin may give, remove or edit a grant-restricted role. Unlike a protected role,
     * holding it does not lock the account, and Admins still see it.
     */
    @Column(name = "grant_restricted", nullable = false)
    private boolean grantRestricted = false;

    // Getters and setters
    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    public boolean isActive() {
        return active;
    }

    public void setActive(boolean active) {
        this.active = active;
    }

    public boolean isProtectedRole() {
        return protectedRole;
    }

    public void setProtectedRole(boolean protectedRole) {
        this.protectedRole = protectedRole;
    }

    public boolean isGrantRestricted() {
        return grantRestricted;
    }

    public void setGrantRestricted(boolean grantRestricted) {
        this.grantRestricted = grantRestricted;
    }
}
