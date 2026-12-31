package com.acme.rsvp.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import com.acme.rsvp.model.AccountStatus;
import com.acme.rsvp.model.Person;
import com.acme.rsvp.model.Role;
import com.acme.rsvp.repository.PersonRepository;
import com.acme.rsvp.repository.RoleRepository;
import com.acme.rsvp.support.PostgresIntegrationTest;
import com.acme.rsvp.support.TestData;

/**
 * An Admin must not be able to reach a protected role, directly or by taking over an account that
 * holds one. Only a Super Admin may.
 */
class ProtectedAccountsTest extends PostgresIntegrationTest {

  static final String USER = "USER";
  static final String ADMIN = "ADMIN";
  static final String SUPER_ADMIN = "SUPER_ADMIN";
  static final String TAKHMEEN = "FMB_TAKHMEEN";
  static final String TREASURER = "FMB_TREASURER";
  static final String NIYAZ = "NIYAZ_COORDINATOR";
  static final String SHOPPING = "SHOPPING_COORDINATOR";

  @Autowired MockMvc mvc;
  @Autowired TestData data;
  @Autowired PersonRepository persons;
  @Autowired RoleRepository roles;

  private int call(Person actor, HttpMethod method, String path, String json) throws Exception {
    var req = request(method, path).cookie(data.session(actor));
    if (json != null) req.contentType(MediaType.APPLICATION_JSON).content(json);
    return mvc.perform(req).andReturn().getResponse().getStatus();
  }

  private int setRoles(Person actor, Person target, String rolesJson) throws Exception {
    return call(actor, HttpMethod.PUT, "/api/admin/users/" + target.getId() + "/roles",
        "{\"roles\":" + rolesJson + "}");
  }

  private String body(Person actor, String path) throws Exception {
    return mvc.perform(request(HttpMethod.GET, path).cookie(data.session(actor)))
        .andReturn().getResponse().getContentAsString();
  }

  private Person reload(Person p) {
    return persons.findById(p.getId()).orElseThrow();
  }

  @Test
  void superAdminCanUseAdminScreens() throws Exception {
    Person superAdmin = data.person(true, SUPER_ADMIN);
    assertThat(call(superAdmin, HttpMethod.GET, "/api/admin/users", null)).isEqualTo(200);
  }

  @Test
  void adminCannotGiveAProtectedRole() throws Exception {
    Person admin = data.person(true, ADMIN);
    for (String role : new String[] {SUPER_ADMIN, TAKHMEEN, TREASURER, ADMIN}) {
      Person member = data.person(true, USER);
      assertThat(setRoles(admin, member, "[\"USER\",\"" + role + "\"]")).as(role).isEqualTo(403);
      assertThat(reload(member).getRoles()).as(role).containsExactly(USER);
    }
  }

  @Test
  void adminCannotGiveThemselvesAFinanceRole() throws Exception {
    Person admin = data.person(true, ADMIN);
    assertThat(setRoles(admin, admin, "[\"ADMIN\",\"FMB_TREASURER\"]")).isEqualTo(403);
    assertThat(reload(admin).getRoles()).containsExactly(ADMIN);
  }

  /**
   * The Shopping Coordinator reads every shopper's receipts, so only the Super Admin gives or removes
   * it. Unlike a protected role it does not lock the holder's account, and Admins still see it.
   */
  @Test
  void onlyTheSuperAdminGivesOrRemovesShoppingCoordinator() throws Exception {
    Person admin = data.person(true, ADMIN);
    assertThat(setRoles(admin, admin, "[\"ADMIN\",\"" + SHOPPING + "\"]")).isEqualTo(403);
    assertThat(reload(admin).getRoles()).containsExactly(ADMIN);
    Person member = data.person(true, USER);
    assertThat(setRoles(admin, member, "[\"USER\",\"" + SHOPPING + "\"]")).isEqualTo(403);
    assertThat(reload(member).getRoles()).containsExactly(USER);

    Person superAdmin = data.person(true, SUPER_ADMIN);
    assertThat(setRoles(superAdmin, member, "[\"USER\",\"" + SHOPPING + "\"]")).isEqualTo(200);
    assertThat(reload(member).getRoles()).containsExactlyInAnyOrder(USER, SHOPPING);

    // An Admin cannot take it away.
    assertThat(setRoles(admin, member, "[\"USER\"]")).isEqualTo(403);
    assertThat(reload(member).getRoles()).containsExactlyInAnyOrder(USER, SHOPPING);

    assertThat(setRoles(superAdmin, member, "[\"USER\"]")).isEqualTo(200);
    assertThat(reload(member).getRoles()).containsExactly(USER);
  }

  @Test
  void anAdminStillManagesAShoppingCoordinatorsAccount() throws Exception {
    Person admin = data.person(true, ADMIN);
    Person lead = data.person(true, USER, SHOPPING);
    String base = "/api/admin/users/" + lead.getId();

    assertThat(body(admin, base)).contains("\"locked\":false", SHOPPING);
    assertThat(call(admin, HttpMethod.PUT, base + "/info",
        "{\"firstName\":\"Shop\",\"lastName\":\"Lead\",\"email\":\"lead" + lead.getItsNumber()
            + "@example.com\"}")).isEqualTo(200);
    // Another ordinary role, with the Shopping Coordinator kept as it is: not a change to it.
    assertThat(setRoles(admin, lead, "[\"USER\",\"" + SHOPPING + "\",\"" + NIYAZ + "\"]")).isEqualTo(200);
    Person after = reload(lead);
    assertThat(after.getRoles()).containsExactlyInAnyOrder(USER, SHOPPING, NIYAZ);
    assertThat(after.getFirstName()).isEqualTo("Shop");
  }

  @Test
  void anAdminSeesShoppingCoordinatorButCannotChangeTheRole() throws Exception {
    Person admin = data.person(true, ADMIN);
    String listed = body(admin, "/api/roles");
    assertThat(listed).contains(SHOPPING);
    assertThat(listed).contains("\"grantRestricted\":true");
    Role shopping = roles.findByName(SHOPPING).orElseThrow();
    assertThat(shopping.isProtectedRole()).isFalse();
    String base = "/api/roles/" + shopping.getId();
    assertThat(call(admin, HttpMethod.PUT, base, "{\"description\":\"changed\"}")).isEqualTo(403);
    assertThat(call(admin, HttpMethod.PUT, base + "/deactivate", null)).isEqualTo(403);
    assertThat(roles.findByName(SHOPPING).orElseThrow().isActive()).isTrue();
    // There is no way to delete a role through the API at all.
    assertThat(call(admin, HttpMethod.DELETE, base, null)).isNotEqualTo(200);
  }

  @Test
  void adminCannotRemoveAnotherAdmin() throws Exception {
    Person admin = data.person(true, ADMIN);
    Person other = data.person(true, ADMIN);
    assertThat(setRoles(admin, other, "[\"USER\"]")).isEqualTo(403);
    assertThat(reload(other).getRoles()).containsExactly(ADMIN);
  }

  @Test
  void adminCannotChangeAProtectedAccount() throws Exception {
    Person admin = data.person(true, ADMIN);
    Person treasurer = data.person(true, USER, TREASURER);
    String email = treasurer.getEmail();
    String base = "/api/admin/users/" + treasurer.getId();

    assertThat(call(admin, HttpMethod.PUT, base + "/info",
        "{\"firstName\":\"A\",\"lastName\":\"B\",\"email\":\"taken-over@example.com\"}")).isEqualTo(403);
    assertThat(call(admin, HttpMethod.PUT, base + "/status", "{\"status\":\"LOCKED\"}")).isEqualTo(403);
    assertThat(call(admin, HttpMethod.PUT, base + "/user-type", "{\"userType\":\"MEHMAAN\"}")).isEqualTo(403);
    assertThat(call(admin, HttpMethod.PUT, base + "/extend",
        "{\"newExpiresAt\":\"2030-01-01T00:00:00Z\"}")).isEqualTo(403);
    assertThat(call(admin, HttpMethod.POST, base + "/convert-to-registered", null)).isEqualTo(403);
    // An ordinary role change on a protected account is refused too.
    assertThat(setRoles(admin, treasurer, "[\"USER\",\"FMB_TREASURER\",\"NIYAZ_COORDINATOR\"]")).isEqualTo(403);

    Person after = reload(treasurer);
    assertThat(after.getEmail()).isEqualTo(email);
    assertThat(after.getAccountStatus()).isEqualTo(AccountStatus.ACTIVE);
    assertThat(after.getRoles()).containsExactlyInAnyOrder(USER, TREASURER);
  }

  @Test
  void adminCannotCreateAUserWithAProtectedRole() throws Exception {
    Person admin = data.person(true, ADMIN);
    String its = TestData.nextIts();
    String body = "{\"itsNumber\":\"" + its + "\",\"firstName\":\"New\",\"lastName\":\"Person\","
        + "\"email\":\"new" + its + "@example.com\",\"password\":\"password1\","
        + "\"roles\":[\"USER\",\"FMB_TAKHMEEN\"]}";
    assertThat(call(admin, HttpMethod.POST, "/api/admin/users", body)).isEqualTo(403);
    assertThat(persons.existsByItsNumber(its)).isFalse();
  }

  @Test
  void adminCannotEditOrDeactivateAProtectedRole() throws Exception {
    Person admin = data.person(true, ADMIN);
    Role treasurer = roles.findByName(TREASURER).orElseThrow();
    String base = "/api/roles/" + treasurer.getId();
    assertThat(call(admin, HttpMethod.PUT, base, "{\"description\":\"changed\"}")).isEqualTo(403);
    assertThat(call(admin, HttpMethod.PUT, base + "/deactivate", null)).isEqualTo(403);
    assertThat(call(admin, HttpMethod.PUT, base + "/activate", null)).isEqualTo(403);
    assertThat(roles.findByName(TREASURER).orElseThrow().isActive()).isTrue();
  }

  @Test
  void nobodyCanDeactivateAProtectedRole() throws Exception {
    Person superAdmin = data.person(true, SUPER_ADMIN);
    Role treasurer = roles.findByName(TREASURER).orElseThrow();
    assertThat(call(superAdmin, HttpMethod.PUT, "/api/roles/" + treasurer.getId() + "/deactivate", null))
        .isEqualTo(400);
    assertThat(roles.findByName(TREASURER).orElseThrow().isActive()).isTrue();
  }

  @Test
  void adminStillManagesOrdinaryUsersAndRoles() throws Exception {
    Person admin = data.person(true, ADMIN);
    Person member = data.person(true, USER);
    assertThat(setRoles(admin, member, "[\"USER\",\"NIYAZ_COORDINATOR\"]")).isEqualTo(200);
    assertThat(reload(member).getRoles()).containsExactlyInAnyOrder(USER, NIYAZ);
    assertThat(call(admin, HttpMethod.PUT, "/api/admin/users/" + member.getId() + "/status",
        "{\"status\":\"LOCKED\"}")).isEqualTo(200);
  }

  @Test
  void superAdminCanDoAllOfIt() throws Exception {
    Person superAdmin = data.person(true, SUPER_ADMIN);
    Person member = data.person(true, USER);
    assertThat(setRoles(superAdmin, member, "[\"USER\",\"FMB_TREASURER\"]")).isEqualTo(200);
    assertThat(reload(member).getRoles()).containsExactlyInAnyOrder(USER, TREASURER);

    assertThat(call(superAdmin, HttpMethod.PUT, "/api/admin/users/" + member.getId() + "/status",
        "{\"status\":\"LOCKED\"}")).isEqualTo(200);
    assertThat(setRoles(superAdmin, member, "[\"USER\",\"ADMIN\"]")).isEqualTo(200);
    assertThat(reload(member).getRoles()).containsExactlyInAnyOrder(USER, ADMIN);

    Role treasurer = roles.findByName(TREASURER).orElseThrow();
    assertThat(call(superAdmin, HttpMethod.PUT, "/api/roles/" + treasurer.getId(),
        "{\"description\":\"FMB treasurer\"}")).isEqualTo(200);
  }

  @Test
  void adminIsNotShownProtectedRolesTheyDoNotHold() throws Exception {
    Person admin = data.person(true, ADMIN);
    for (String path : new String[] {"/api/roles", "/api/roles/active"}) {
      String listed = body(admin, path);
      assertThat(listed).as(path).doesNotContain(SUPER_ADMIN, TAKHMEEN, TREASURER);
      // Their own role stays, and so do the ordinary ones.
      assertThat(listed).as(path).contains("\"ADMIN\"", NIYAZ);
    }
    // Asking for one by id answers the same as a role that does not exist.
    long hidden = roles.findByName(TREASURER).orElseThrow().getId();
    assertThat(call(admin, HttpMethod.GET, "/api/roles/" + hidden, null))
        .isEqualTo(call(admin, HttpMethod.GET, "/api/roles/999999999", null));
    assertThat(body(admin, "/api/roles/" + hidden)).doesNotContain(TREASURER);
  }

  @Test
  void anAdminWhoIsAlsoTreasurerSeesThatRoleOnly() throws Exception {
    Person both = data.person(true, ADMIN, TREASURER);
    assertThat(body(both, "/api/roles")).contains(TREASURER).doesNotContain(SUPER_ADMIN, TAKHMEEN);
  }

  @Test
  void superAdminIsShownEveryRole() throws Exception {
    Person superAdmin = data.person(true, SUPER_ADMIN);
    assertThat(body(superAdmin, "/api/roles")).contains(SUPER_ADMIN, TAKHMEEN, TREASURER, "\"ADMIN\"");
  }

  @Test
  void adminSeesProtectedAccountsAsLockedWithoutTheRoleNames() throws Exception {
    Person admin = data.person(true, ADMIN);
    Person treasurer = data.person(true, USER, TREASURER);
    Person member = data.person(true, USER);

    String one = body(admin, "/api/admin/users/" + treasurer.getId());
    assertThat(one).contains("\"locked\":true").doesNotContain(TREASURER);
    assertThat(body(admin, "/api/admin/users/" + member.getId())).contains("\"locked\":false");
    assertThat(body(admin, "/api/admin/users")).doesNotContain(SUPER_ADMIN, TAKHMEEN, TREASURER);

    Person superAdmin = data.person(true, SUPER_ADMIN);
    assertThat(body(superAdmin, "/api/admin/users/" + treasurer.getId()))
        .contains("\"locked\":false", TREASURER);
  }

  @Test
  void theLastSuperAdminKeepsTheRole() throws Exception {
    // The migration may already have made someone a Super Admin; clear them so this one is the last.
    for (Person p : persons.findAll()) {
      if (p.getRoles().contains(SUPER_ADMIN)) {
        p.getRoles().remove(SUPER_ADMIN);
        persons.saveAndFlush(p);
      }
    }
    Person only = data.person(true, SUPER_ADMIN);
    assertThat(setRoles(only, only, "[\"USER\"]")).isEqualTo(400);
    assertThat(reload(only).getRoles()).containsExactly(SUPER_ADMIN);

    Person second = data.person(true, SUPER_ADMIN);
    assertThat(setRoles(only, second, "[\"USER\"]")).isEqualTo(200);
  }
}
