package com.acme.rsvp.service;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.crypto.password.PasswordEncoder;

import com.acme.rsvp.dto.auth.PasswordChangeRequest;
import com.acme.rsvp.dto.auth.UnauthPasswordChangeRequest;
import com.acme.rsvp.model.Person;
import com.acme.rsvp.repository.PersonRepository;
import com.acme.rsvp.support.PostgresIntegrationTest;
import com.acme.rsvp.support.TestData;

/** Finance screens will refuse an account that has never changed its password, so this must be recorded. */
class PasswordChangedTrackingTest extends PostgresIntegrationTest {

  @Autowired AuthService auth;
  @Autowired TestData data;
  @Autowired PersonRepository persons;
  @Autowired PasswordEncoder encoder;

  private Person withPassword(String raw) {
    Person p = data.person(true);
    p.setPasswordHash(encoder.encode(raw));
    return persons.saveAndFlush(p);
  }

  @Test
  void aFreshAccountHasNotChangedItsPassword() {
    assertThat(withPassword("default1").getPasswordChangedAt()).isNull();
  }

  @Test
  void changingWhileLoggedInIsRecorded() {
    Person p = withPassword("default1");
    auth.changePassword(p, new PasswordChangeRequest("default1", "myOwnPassword9"));
    assertThat(persons.findById(p.getId()).orElseThrow().getPasswordChangedAt()).isNotNull();
  }

  @Test
  void changingFromTheLoginPageIsRecorded() {
    Person p = withPassword("default1");
    auth.changePasswordUnauthenticated(
        new UnauthPasswordChangeRequest(p.getItsNumber(), "default1", "myOwnPassword9"));
    assertThat(persons.findById(p.getId()).orElseThrow().getPasswordChangedAt()).isNotNull();
  }
}
