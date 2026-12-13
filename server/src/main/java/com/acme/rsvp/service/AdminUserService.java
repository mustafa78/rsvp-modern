package com.acme.rsvp.service;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.acme.rsvp.dto.AdminUserDtos.CreateUserRequest;
import com.acme.rsvp.dto.AdminUserDtos.ExtendExpirationRequest;
import com.acme.rsvp.dto.AdminUserDtos.UpdateRolesRequest;
import com.acme.rsvp.dto.AdminUserDtos.UpdateStatusRequest;
import com.acme.rsvp.dto.AdminUserDtos.UpdateUserInfoRequest;
import com.acme.rsvp.dto.AdminUserDtos.UpdateUserTypeRequest;
import com.acme.rsvp.dto.AdminUserDtos.UserListDto;
import com.acme.rsvp.model.AccountStatus;
import com.acme.rsvp.model.Person;
import com.acme.rsvp.model.UserType;
import com.acme.rsvp.repository.FamilyMemberRepository;
import com.acme.rsvp.repository.PersonRepository;
import com.acme.rsvp.repository.PickupZoneRepository;

@Service
@Transactional(readOnly = true)
public class AdminUserService {

    private final PersonRepository personRepository;
    private final PickupZoneRepository pickupZoneRepository;
    private final FamilyMemberRepository familyMemberRepository;
    private final PasswordEncoder passwordEncoder;
    private final ProtectedRoleGuard guard;

    public AdminUserService(PersonRepository personRepository, PickupZoneRepository pickupZoneRepository,
            FamilyMemberRepository familyMemberRepository, PasswordEncoder passwordEncoder,
            ProtectedRoleGuard guard) {
        this.personRepository = personRepository;
        this.pickupZoneRepository = pickupZoneRepository;
        this.familyMemberRepository = familyMemberRepository;
        this.passwordEncoder = passwordEncoder;
        this.guard = guard;
    }

    public List<UserListDto> listAllUsers(Person actor) {
        Set<String> protectedNames = guard.protectedRoleNames();
        Set<String> hidden = guard.hiddenRoleNames(actor);
        boolean superAdmin = guard.isSuperAdmin(actor);
        return personRepository.findAll().stream()
                .map(p -> toDto(p, protectedNames, hidden, superAdmin))
                .toList();
    }

    @Transactional
    public UserListDto createUser(Person actor, CreateUserRequest request) {
        // A new account starts with no roles, so any protected role requested is one being given.
        guard.checkRoleChange(actor, Set.of(), request.roles() == null ? Set.of() : request.roles());

        // Check for duplicate ITS number
        if (personRepository.existsByItsNumber(request.itsNumber())) {
            throw new IllegalArgumentException("ITS number already exists: " + request.itsNumber());
        }
        if (familyMemberRepository.existsByItsNumber(request.itsNumber())) {
            throw new IllegalArgumentException("ITS number " + request.itsNumber()
                    + " is saved as a family member. Remove or change that family member first.");
        }
        // Check for duplicate email
        if (personRepository.existsByEmail(request.email())) {
            throw new IllegalArgumentException("Email already exists: " + request.email());
        }

        Person person = new Person();
        person.setItsNumber(request.itsNumber());
        person.setFirstName(request.firstName());
        person.setLastName(request.lastName());
        person.setEmail(request.email());
        person.setPhone(request.phone());
        person.setPasswordHash(passwordEncoder.encode(request.password()));
        person.setAccountStatus(AccountStatus.ACTIVE);

        // Set roles (default to USER if none provided)
        if (request.roles() != null && !request.roles().isEmpty()) {
            person.setRoles(new HashSet<>(request.roles()));
        } else {
            Set<String> defaultRoles = new HashSet<>();
            defaultRoles.add("USER");
            person.setRoles(defaultRoles);
        }

        // Set pickup zone if provided
        if (request.pickupZoneId() != null) {
            pickupZoneRepository.findById(request.pickupZoneId())
                    .ifPresent(person::setPickupZone);
        }

        // Set user type and expiration
        UserType userType = request.userType() != null ? request.userType() : UserType.REGISTERED;
        person.setUserType(userType);

        if (request.accountExpiresAt() != null) {
            person.setAccountExpiresAt(request.accountExpiresAt());
        } else {
            person.setAccountExpiresAt(calculateDefaultExpiration(userType));
        }

        // Set HOF (default to true if not provided)
        person.setHof(request.isHof() == null || request.isHof());

        return toDto(actor, personRepository.save(person));
    }

    public UserListDto getUser(Person actor, Long id) {
        Person person = personRepository.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("User not found: " + id));
        return toDto(actor, person);
    }

    @Transactional
    public UserListDto updateRoles(Person actor, Long id, UpdateRolesRequest request) {
        Person person = personRepository.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("User not found: " + id));
        guard.checkCanChangeAccount(actor, person);
        guard.checkRoleChange(actor, person.getRoles(), request.roles());
        // Never leave the system without a Super Admin: nobody else could appoint one.
        if (person.getRoles().contains(ProtectedRoleGuard.SUPER_ADMIN)
                && !request.roles().contains(ProtectedRoleGuard.SUPER_ADMIN)
                && personRepository.countByRole(ProtectedRoleGuard.SUPER_ADMIN) <= 1) {
            throw new IllegalStateException("There must always be at least one Super Admin.");
        }
        person.setRoles(new HashSet<>(request.roles()));
        return toDto(actor, personRepository.save(person));
    }

    @Transactional
    public UserListDto updateStatus(Person actor, Long id, UpdateStatusRequest request) {
        Person person = personRepository.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("User not found: " + id));
        guard.checkCanChangeAccount(actor, person);
        person.setAccountStatus(request.status());
        // Reset failed login count if activating
        if (request.status() == AccountStatus.ACTIVE) {
            person.setFailedLoginCount(0);
        }
        return toDto(actor, personRepository.save(person));
    }

    @Transactional
    public UserListDto updateUserInfo(Person actor, Long id, UpdateUserInfoRequest request) {
        Person person = personRepository.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("User not found: " + id));
        guard.checkCanChangeAccount(actor, person);

        // Check for duplicate email if changing
        if (!person.getEmail().equals(request.email()) && personRepository.existsByEmail(request.email())) {
            throw new IllegalArgumentException("Email already exists: " + request.email());
        }

        person.setFirstName(request.firstName());
        person.setLastName(request.lastName());
        person.setEmail(request.email());
        person.setPhone(request.phone());

        // Update pickup zone
        if (request.pickupZoneId() != null) {
            pickupZoneRepository.findById(request.pickupZoneId())
                    .ifPresent(person::setPickupZone);
        } else {
            person.setPickupZone(null);
        }

        // Update HOF if provided
        if (request.isHof() != null) {
            person.setHof(request.isHof());
        }

        return toDto(actor, personRepository.save(person));
    }

    @Transactional
    public UserListDto updateUserType(Person actor, Long id, UpdateUserTypeRequest request) {
        Person person = personRepository.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("User not found: " + id));
        guard.checkCanChangeAccount(actor, person);
        person.setUserType(request.userType());

        if (request.accountExpiresAt() != null) {
            person.setAccountExpiresAt(request.accountExpiresAt());
        } else {
            person.setAccountExpiresAt(calculateDefaultExpiration(request.userType()));
        }

        return toDto(actor, personRepository.save(person));
    }

    @Transactional
    public UserListDto extendExpiration(Person actor, Long id, ExtendExpirationRequest request) {
        Person person = personRepository.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("User not found: " + id));
        guard.checkCanChangeAccount(actor, person);
        person.setAccountExpiresAt(request.newExpiresAt());
        return toDto(actor, personRepository.save(person));
    }

    @Transactional
    public UserListDto convertToRegistered(Person actor, Long id) {
        Person person = personRepository.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("User not found: " + id));
        guard.checkCanChangeAccount(actor, person);
        person.setUserType(UserType.REGISTERED);
        person.setAccountExpiresAt(null);
        return toDto(actor, personRepository.save(person));
    }

    private Instant calculateDefaultExpiration(UserType userType) {
        return switch (userType) {
            case STUDENT -> Instant.now().plus(60, ChronoUnit.DAYS);
            case MEHMAAN -> Instant.now().plus(30, ChronoUnit.DAYS);
            case REGISTERED -> null;
        };
    }

    private UserListDto toDto(Person actor, Person p) {
        return toDto(p, guard.protectedRoleNames(), guard.hiddenRoleNames(actor), guard.isSuperAdmin(actor));
    }

    /**
     * What the actor is shown of an account. Roles the actor may not see are left out, and
     * {@code locked} says the account is out of the actor's reach without saying why.
     */
    private UserListDto toDto(Person p, Set<String> protectedNames, Set<String> hidden, boolean superAdmin) {
        Set<String> shown = new HashSet<>(p.getRoles());
        shown.removeAll(hidden);
        boolean locked = !superAdmin && p.getRoles().stream().anyMatch(protectedNames::contains);
        return new UserListDto(
                p.getId(),
                p.getItsNumber(),
                p.getFirstName(),
                p.getLastName(),
                p.getEmail(),
                p.getPhone(),
                shown,
                locked,
                p.getAccountStatus(),
                p.getUserType(),
                p.getAccountExpiresAt(),
                p.isExpired(),
                p.isHof(),
                p.getPickupZone() != null ? p.getPickupZone().getId() : null,
                p.getPickupZone() != null ? p.getPickupZone().getName() : null,
                p.getLastLoginAt());
    }
}
