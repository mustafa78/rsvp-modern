package com.acme.rsvp.migration;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import com.acme.rsvp.model.Person;
import com.acme.rsvp.support.PostgresIntegrationTest;
import com.acme.rsvp.support.TestData;

class V39MigrationTest extends PostgresIntegrationTest {

  @Autowired JdbcTemplate jdbc;
  @Autowired TestData data;

  @Test
  void exactlyTheAdminAndFinanceRolesAreProtected() {
    List<String> names = jdbc.queryForList(
        "select name from roles where protected_role order by name", String.class);
    // The four from V39, and the expense finance roles added by V44 (SHOPPER is not protected).
    assertThat(names).containsExactly("ADMIN", "FMB_SECRETARY", "FMB_TAKHMEEN", "FMB_TREASURER",
        "NIYAZ_SECRETARY", "NIYAZ_TREASURER", "SUPER_ADMIN");
  }

  @Test
  void onlyTheShoppingCoordinatorIsGrantRestricted() {
    // V45: only a Super Admin gives or removes it, but it does not lock the account.
    assertThat(jdbc.queryForList("select name from roles where grant_restricted order by name", String.class))
        .containsExactly("SHOPPING_COORDINATOR");
  }

  @Test
  void newRolesAreActive() {
    assertThat(jdbc.queryForObject(
        "select count(*) from roles where active and name in ('SUPER_ADMIN','FMB_TAKHMEEN','FMB_TREASURER')",
        Integer.class)).isEqualTo(3);
  }

  @Test
  void passwordChangedAtStartsEmpty() {
    Person p = data.person(true);
    assertThat(jdbc.queryForObject(
        "select password_changed_at from persons where id = ?", java.sql.Timestamp.class, p.getId())).isNull();
  }
}
