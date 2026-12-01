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
  void exactlyTheFourRolesAreProtected() {
    List<String> names = jdbc.queryForList(
        "select name from roles where protected_role order by name", String.class);
    assertThat(names).containsExactly("ADMIN", "FMB_TAKHMEEN", "FMB_TREASURER", "SUPER_ADMIN");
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
