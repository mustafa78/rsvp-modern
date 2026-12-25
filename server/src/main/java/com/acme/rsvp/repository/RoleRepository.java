package com.acme.rsvp.repository;

import com.acme.rsvp.model.Role;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface RoleRepository extends JpaRepository<Role, Long> {

    Optional<Role> findByName(String name);

    List<Role> findByActiveTrue();

    List<Role> findAllByOrderByNameAsc();

    boolean existsByName(String name);

    List<Role> findByProtectedRoleTrue();

    /** Roles only a Super Admin may give or remove: the protected ones and the grant-restricted ones. */
    List<Role> findByProtectedRoleTrueOrGrantRestrictedTrue();
}
