package com.acme.rsvp.finance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import com.acme.rsvp.model.Person;
import com.acme.rsvp.repository.PersonRepository;
import com.acme.rsvp.service.EmailService;
import com.acme.rsvp.support.PostgresIntegrationTest;
import com.acme.rsvp.support.TestData;

/** Balance-due reminders: who may send them, who receives one, and what the email may contain. */
class FinanceReminderTest extends PostgresIntegrationTest {

  @Autowired MockMvc mvc;
  @Autowired TestData data;
  @Autowired PersonRepository persons;
  @Autowired FinanceDepartmentRepository departments;
  @Autowired FinanceYearRepository years;
  @Autowired FinanceReminderRepository reminders;
  @MockitoBean EmailService email;
  private final ObjectMapper json = new ObjectMapper();

  private Person who(String... roles) {
    Person p = data.person(true, roles);
    p.setPasswordChangedAt(Instant.now());
    return persons.saveAndFlush(p);
  }

  private FinanceYear year(FinanceYear.Status status) {
    FinanceYear y = new FinanceYear();
    y.setDepartment(departments.findByCode("FMB").orElseThrow());
    y.setLabel("R-" + status);
    y.setStartsOn(LocalDate.of(2027, 3, 10));
    y.setEndsOn(LocalDate.of(2028, 2, 26));
    y.setFirstUnitRate(new BigDecimal("786.00"));
    y.setMultiUnitRate(new BigDecimal("553.00"));
    y.setStatus(status);
    return years.saveAndFlush(y);
  }

  private MockHttpServletResponse call(Person actor, HttpMethod method, String path, String body) throws Exception {
    var req = request(method, "/api/finance" + path).cookie(data.session(actor));
    if (body != null) req.contentType(MediaType.APPLICATION_JSON).content(body);
    return mvc.perform(req).andReturn().getResponse();
  }

  private void takhmeen(Person janab, FinanceYear y, Person family, int units, int amount) throws Exception {
    assertThat(call(janab, HttpMethod.PUT, "/FMB/years/" + y.getId() + "/families/" + family.getId()
        + "/pledges/TAKHMEEN", "{\"units\":" + units + ",\"amount\":" + amount + "}").getStatus()).isEqualTo(200);
  }

  private void pay(Person treasurer, FinanceYear y, Person family, String amount) throws Exception {
    assertThat(call(treasurer, HttpMethod.POST, "/FMB/years/" + y.getId() + "/payments",
        "{\"personId\":" + family.getId() + ",\"paidOn\":\"" + LocalDate.now() + "\",\"method\":\"CHECK\","
            + "\"lines\":[{\"kind\":\"TAKHMEEN\",\"amount\":" + amount + "}]}").getStatus()).isEqualTo(200);
  }

  private JsonNode preview(Person actor, FinanceYear y) throws Exception {
    MockHttpServletResponse res = call(actor, HttpMethod.GET, "/FMB/years/" + y.getId() + "/reminders/preview", null);
    assertThat(res.getStatus()).isEqualTo(200);
    return json.readTree(res.getContentAsString());
  }

  private JsonNode row(JsonNode preview, Person family) {
    for (JsonNode r : preview.get("families")) {
      if (r.get("personId").asLong() == family.getId()) return r;
    }
    return null;
  }

  private String send(Person... families) {
    StringBuilder ids = new StringBuilder();
    for (Person f : families) ids.append(ids.length() == 0 ? "" : ",").append(f.getId());
    return "{\"personIds\":[" + ids + "],\"howToPay\":\"Zelle to the FMB account, or a check to the treasurer.\"}";
  }

  @Test
  void onlyTheTreasurerAndTheSuperAdminCanPreviewOrSend() throws Exception {
    FinanceYear y = year(FinanceYear.Status.OPEN);
    Person family = data.person(true);
    String previewPath = "/FMB/years/" + y.getId() + "/reminders/preview";
    String sendPath = "/FMB/years/" + y.getId() + "/reminders/send";
    for (String role : new String[] {"FMB_TAKHMEEN", "ADMIN", "USER"}) {
      Person p = who(role);
      assertThat(call(p, HttpMethod.GET, previewPath, null).getStatus()).as(role).isEqualTo(403);
      assertThat(call(p, HttpMethod.POST, sendPath, send(family)).getStatus()).as(role).isEqualTo(403);
    }
    assertThat(call(who("FMB_TREASURER"), HttpMethod.GET, previewPath, null).getStatus()).isEqualTo(200);
    assertThat(call(who("SUPER_ADMIN"), HttpMethod.GET, previewPath, null).getStatus()).isEqualTo(200);
    verify(email, never()).sendPrivate(any(), any(), any(), any());
  }

  @Test
  void thePreviewListsOnlyFamiliesThatOweSomething() throws Exception {
    FinanceYear y = year(FinanceYear.Status.OPEN);
    Person janab = who("FMB_TAKHMEEN");
    Person treasurer = who("FMB_TREASURER");
    Person owes = data.person(true);
    Person paid = data.person(true);
    Person notDone = data.person(true);
    takhmeen(janab, y, owes, 3, 1659);
    takhmeen(janab, y, paid, 1, 786);
    pay(treasurer, y, owes, "659");
    pay(treasurer, y, paid, "786");

    JsonNode p = preview(treasurer, y);
    assertThat(row(p, owes).get("due").decimalValue()).isEqualByComparingTo("1000");
    assertThat(row(p, owes).get("timesReminded").asInt()).isZero();
    assertThat(row(p, paid)).isNull();
    assertThat(row(p, notDone)).isNull();
  }

  @Test
  void nothingIsSentWhenEmailIsNotSetUp() throws Exception {
    when(email.isEnabled()).thenReturn(false);
    FinanceYear y = year(FinanceYear.Status.OPEN);
    Person janab = who("FMB_TAKHMEEN");
    Person treasurer = who("FMB_TREASURER");
    Person owes = data.person(true);
    takhmeen(janab, y, owes, 1, 786);

    assertThat(preview(treasurer, y).get("emailReady").asBoolean()).isFalse();
    MockHttpServletResponse res = call(treasurer, HttpMethod.POST, "/FMB/years/" + y.getId() + "/reminders/send", send(owes));
    assertThat(res.getStatus()).isEqualTo(409);
    assertThat(res.getContentAsString()).contains("Email is not set up");
    assertThat(reminders.findByYearId(y.getId())).isEmpty();
    verify(email, never()).sendPrivate(any(), any(), any(), any());
    verify(email, never()).sendEmail(any(), any(), any(), any());
  }

  @Test
  void aReminderGoesOnlyToTheChosenFamilyWithItsOwnFigures() throws Exception {
    when(email.isEnabled()).thenReturn(true);
    when(email.sendPrivate(any(), any(), any(), any())).thenReturn(true);
    FinanceYear y = year(FinanceYear.Status.OPEN);
    Person janab = who("FMB_TAKHMEEN");
    Person treasurer = who("FMB_TREASURER");
    Person chosen = data.person(true);
    Person other = data.person(true);
    takhmeen(janab, y, chosen, 3, 1659);
    takhmeen(janab, y, other, 2, 1106);
    pay(treasurer, y, chosen, "659");

    JsonNode result = json.readTree(
        call(treasurer, HttpMethod.POST, "/FMB/years/" + y.getId() + "/reminders/send", send(chosen)).getContentAsString());
    assertThat(result.get("sent").asInt()).isEqualTo(1);

    ArgumentCaptor<String> subject = ArgumentCaptor.forClass(String.class);
    ArgumentCaptor<String> html = ArgumentCaptor.forClass(String.class);
    ArgumentCaptor<String> text = ArgumentCaptor.forClass(String.class);
    verify(email).sendPrivate(eq(chosen.getEmail()), subject.capture(), html.capture(), text.capture());
    verify(email, never()).sendPrivate(eq(other.getEmail()), any(), any(), any());

    // No amount in the subject: it shows in notifications and inbox lists.
    assertThat(subject.getValue()).contains("R-OPEN").doesNotContain("$").doesNotContain("1,000").doesNotContain("1659");
    assertThat(text.getValue()).contains("Takhmeen: $1,659, paid $659, balance $1,000")
        .contains("Balance due: $1,000").contains("Zelle to the FMB account");
    assertThat(html.getValue()).contains("Balance due: $1,000");
    // Nothing about the other family.
    assertThat(text.getValue()).doesNotContain("1,106").doesNotContain(other.getLastName());
    assertThat(html.getValue()).doesNotContain("1,106").doesNotContain(other.getLastName());

    JsonNode after = preview(treasurer, y);
    assertThat(row(after, chosen).get("timesReminded").asInt()).isEqualTo(1);
    assertThat(row(after, chosen).get("lastRemindedAt").isNull()).isFalse();
    assertThat(row(after, other).get("timesReminded").asInt()).isZero();
    assertThat(after.get("howToPay").asText()).startsWith("Zelle to the FMB account");
  }

  @Test
  void aFamilyThatHasPaidIsSkippedAndAFailedEmailIsNotRecorded() throws Exception {
    when(email.isEnabled()).thenReturn(true);
    when(email.sendPrivate(any(), any(), any(), any())).thenReturn(false);
    FinanceYear y = year(FinanceYear.Status.OPEN);
    Person janab = who("FMB_TAKHMEEN");
    Person treasurer = who("FMB_TREASURER");
    Person owes = data.person(true);
    Person paid = data.person(true);
    takhmeen(janab, y, owes, 1, 786);
    takhmeen(janab, y, paid, 1, 786);
    pay(treasurer, y, paid, "786");

    JsonNode result = json.readTree(
        call(treasurer, HttpMethod.POST, "/FMB/years/" + y.getId() + "/reminders/send", send(owes, paid)).getContentAsString());
    assertThat(result.get("sent").asInt()).isZero();
    assertThat(result.get("skipped").asInt()).isEqualTo(1);
    assertThat(result.get("failed")).hasSize(1);
    assertThat(reminders.findByYearId(y.getId())).isEmpty();
    verify(email, never()).sendPrivate(eq(paid.getEmail()), any(), any(), any());
  }

  @Test
  void anUnpaidFatehaThaaliIsIncludedInWhatIsDue() throws Exception {
    when(email.isEnabled()).thenReturn(true);
    when(email.sendPrivate(any(), any(), any(), any())).thenReturn(true);
    FinanceYear y = year(FinanceYear.Status.OPEN);
    Person janab = who("FMB_TAKHMEEN");
    Person treasurer = who("FMB_TREASURER");
    Person family = data.person(true);
    takhmeen(janab, y, family, 1, 786);
    pay(treasurer, y, family, "786");
    long type = 0;
    for (JsonNode t : json.readTree(call(treasurer, HttpMethod.GET, "/FMB/contribution-types", null).getContentAsString())) {
      if (t.get("code").asText().equals("HOOB_KHUSHI")) type = t.get("id").asLong();
    }
    call(treasurer, HttpMethod.POST, "/FMB/years/" + y.getId() + "/contributions",
        "{\"typeId\":" + type + ",\"personId\":" + family.getId() + ",\"forDate\":\"2027-05-08\",\"amount\":53}");

    assertThat(row(preview(treasurer, y), family).get("due").decimalValue()).isEqualByComparingTo("53");
    call(treasurer, HttpMethod.POST, "/FMB/years/" + y.getId() + "/reminders/send", send(family));
    ArgumentCaptor<String> text = ArgumentCaptor.forClass(String.class);
    verify(email).sendPrivate(eq(family.getEmail()), any(), any(), text.capture());
    assertThat(text.getValue()).contains("salawat or khushi mithai (May 8, 2027): $53").contains("Balance due: $53");
  }

  @Test
  void remindersAreSentOnlyWhileTheYearIsOpen() throws Exception {
    when(email.isEnabled()).thenReturn(true);
    FinanceYear y = year(FinanceYear.Status.CLOSED);
    Person family = data.person(true);
    assertThat(call(who("FMB_TREASURER"), HttpMethod.POST, "/FMB/years/" + y.getId() + "/reminders/send", send(family))
        .getStatus()).isEqualTo(409);
    verify(email, never()).sendPrivate(any(), any(), any(), any());
  }
}
