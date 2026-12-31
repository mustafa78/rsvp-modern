package com.acme.rsvp.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import com.icegreen.greenmail.util.GreenMail;
import com.icegreen.greenmail.util.ServerSetupTest;

import jakarta.mail.internet.MimeMessage;

/** Sending through an ordinary mail server, against one that runs inside the test. */
class EmailServiceSmtpTest {

  private GreenMail server;
  private EmailService email;

  @BeforeEach
  void start() {
    server = new GreenMail(ServerSetupTest.SMTP.dynamicPort());
    server.start();
    server.setUser("smtp-login@example.test", "smtp-key");
    email = new EmailService();
    set("smtpEnabled", true);
    set("smtpHost", "127.0.0.1");
    set("smtpPort", server.getSmtp().getPort());
    set("smtpUsername", "smtp-login@example.test");
    set("smtpPassword", "smtp-key");
    // The test server has no encryption; real servers do, and the default insists on it.
    set("smtpRequireTls", false);
    set("fromEmail", "noreply@example.test");
    set("fromName", "Test Jamaat");
    set("enabled", false);
    set("sendGridApiKey", "");
  }

  @AfterEach
  void stop() {
    server.stop();
  }

  private void set(String field, Object value) {
    ReflectionTestUtils.setField(email, field, value);
  }

  private static String raw(MimeMessage m) throws Exception {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    m.writeTo(out);
    return out.toString(StandardCharsets.UTF_8);
  }

  @Test
  void aMessageWithAFileAndACopyArrivesAtBoth() throws Exception {
    assertThat(email.isEnabled()).isTrue();
    byte[] pdf = "%PDF-1.4 test".getBytes(StandardCharsets.ISO_8859_1);

    boolean sent = email.sendPrivateWithAttachment("asha@example.test", "records@example.test",
        "FMB payment record No. 7", "<p>Paid</p>", "Paid", "fmb-payment-7.pdf", "application/pdf", pdf);

    assertThat(sent).isTrue();
    MimeMessage[] got = server.getReceivedMessages();
    assertThat(got).hasSize(2);   // one for the person, one for the copy
    String message = raw(got[0]);
    assertThat(got[0].getSubject()).isEqualTo("FMB payment record No. 7");
    assertThat(got[0].getFrom()[0].toString()).contains("Test Jamaat").contains("noreply@example.test");
    assertThat(message).contains("To: asha@example.test").contains("Cc: records@example.test")
        .contains("fmb-payment-7.pdf").contains("application/pdf").contains("<p>Paid</p>");
  }

  @Test
  void anOrdinaryMessageIsSent_andTheSameAddressIsNotCopiedTwice() throws Exception {
    assertThat(email.sendPrivate("asha@example.test", "A subject", "<p>Hello</p>", "Hello")).isTrue();
    assertThat(email.sendPrivateWithAttachment("asha@example.test", "ASHA@example.test", "Again", "<p>x</p>", "x",
        null, null, null)).isTrue();
    assertThat(server.getReceivedMessages()).hasSize(2);
  }

  @Test
  void thePasswordIsNotSentToAServerWithoutEncryption() {
    set("smtpRequireTls", true);
    assertThat(email.sendPrivate("asha@example.test", "A subject", "<p>Hello</p>", "Hello")).isFalse();
    assertThat(server.getReceivedMessages()).isEmpty();
  }

  @Test
  void aServerThatCannotBeReachedIsAFailureNotACrash() {
    server.stop();
    assertThat(email.sendPrivate("asha@example.test", "A subject", "<p>Hello</p>", "Hello")).isFalse();
  }

  @Test
  void withoutItsCredentialsEmailIsOff() {
    set("smtpPassword", "");
    assertThat(email.isEnabled()).isFalse();
    assertThat(email.sendPrivate("asha@example.test", "A subject", "<p>Hello</p>", "Hello")).isFalse();
    assertThat(server.getReceivedMessages()).isEmpty();
  }
}
