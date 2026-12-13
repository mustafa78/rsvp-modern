package com.acme.rsvp.finance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import com.acme.rsvp.finance.FinancePostDatedCheck.Status;
import com.acme.rsvp.model.Person;
import com.acme.rsvp.repository.PersonRepository;
import com.acme.rsvp.support.PostgresIntegrationTest;
import com.acme.rsvp.support.TestData;

/** Post-dated checks: held, deposited, returned, cancelled. Everything goes through the real HTTP layer. */
class FinanceCheckTest extends PostgresIntegrationTest {

  @Autowired MockMvc mvc;
  @Autowired TestData data;
  @Autowired PersonRepository persons;
  @Autowired FinanceDepartmentRepository departments;
  @Autowired FinanceYearRepository years;
  @Autowired FinancePaymentRepository payments;
  @Autowired FinancePostDatedCheckRepository checks;
  private final ObjectMapper json = new ObjectMapper();
  private final LocalDate today = LocalDate.now();

  private Person who(String... roles) {
    Person p = data.person(true, roles);
    p.setPasswordChangedAt(Instant.now());
    return persons.saveAndFlush(p);
  }

  private FinanceYear year(FinanceYear.Status status) {
    FinanceYear y = new FinanceYear();
    y.setDepartment(departments.findByCode("FMB").orElseThrow());
    y.setLabel("K-" + status);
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

  private int status(Person actor, HttpMethod method, String path, String body) throws Exception {
    return call(actor, method, path, body).getStatus();
  }

  private JsonNode read(Person actor, String path) throws Exception {
    MockHttpServletResponse res = call(actor, HttpMethod.GET, path, null);
    assertThat(res.getStatus()).as(path).isEqualTo(200);
    return json.readTree(res.getContentAsString());
  }

  private void takhmeen(Person janab, FinanceYear y, Person family, int units, int amount) throws Exception {
    assertThat(status(janab, HttpMethod.PUT, "/FMB/years/" + y.getId() + "/families/" + family.getId()
        + "/pledges/TAKHMEEN", "{\"units\":" + units + ",\"amount\":" + amount + "}")).isEqualTo(200);
  }

  private String check(LocalDate date, String number, String amount) {
    return "{\"checkDate\":\"" + date + "\",\"checkNumber\":\"" + number + "\",\"amount\":" + amount + "}";
  }

  private String checksFor(Person family, String... lines) {
    return "{\"personId\":" + family.getId() + ",\"kind\":\"TAKHMEEN\",\"checks\":[" + String.join(",", lines) + "]}";
  }

  /** Records the checks and returns their ids in the order given. */
  private List<Long> hold(Person treasurer, FinanceYear y, Person family, String... lines) throws Exception {
    MockHttpServletResponse res = call(treasurer, HttpMethod.POST, "/FMB/years/" + y.getId() + "/checks", checksFor(family, lines));
    assertThat(res.getStatus()).isEqualTo(200);
    List<Long> ids = new java.util.ArrayList<>();
    json.readTree(res.getContentAsString()).forEach(c -> ids.add(c.get("id").asLong()));
    return ids;
  }

  private String ids(Long... ids) {
    return "{\"ids\":" + List.of(ids) + "}";
  }

  private JsonNode row(Person reader, FinanceYear y, Person family) throws Exception {
    for (JsonNode r : read(reader, "/FMB/years/" + y.getId() + "/families").get("families")) {
      if (r.get("personId").asLong() == family.getId()) return r;
    }
    throw new AssertionError("family not in the list");
  }

  /* ------------------------------------------------------------------ who may do what */

  @Test
  void onlyTheTreasurerAndTheSuperAdminRecordChecks() throws Exception {
    FinanceYear y = year(FinanceYear.Status.OPEN);
    Person family = data.person(true);
    String path = "/FMB/years/" + y.getId() + "/checks";
    assertThat(status(who("FMB_TAKHMEEN"), HttpMethod.POST, path, checksFor(family, check(today.plusDays(30), "201", "300")))).isEqualTo(403);
    assertThat(status(who("ADMIN"), HttpMethod.POST, path, checksFor(family, check(today.plusDays(30), "201", "300")))).isEqualTo(403);
    assertThat(checks.findByYearIdOrderByCheckDateAscIdAsc(y.getId())).isEmpty();
    assertThat(status(who("FMB_TREASURER"), HttpMethod.POST, path, checksFor(family, check(today.plusDays(30), "201", "300")))).isEqualTo(200);
    assertThat(status(who("SUPER_ADMIN"), HttpMethod.POST, path, checksFor(family, check(today.plusDays(30), "202", "300")))).isEqualTo(200);
  }

  @Test
  void janabCanSeeChecksButNotDepositOrCancelThem() throws Exception {
    FinanceYear y = year(FinanceYear.Status.OPEN);
    Person janab = who("FMB_TAKHMEEN");
    Person family = data.person(true);
    Long id = hold(who("FMB_TREASURER"), y, family, check(today, "301", "250")).get(0);

    assertThat(read(janab, "/FMB/years/" + y.getId() + "/checks")).hasSize(1);
    assertThat(read(janab, "/FMB/checks/due?on=" + today).get("count").asInt()).isEqualTo(1);
    assertThat(status(janab, HttpMethod.POST, "/FMB/checks/deposit", ids(id))).isEqualTo(403);
    assertThat(status(janab, HttpMethod.POST, "/FMB/checks/" + id + "/cancel", "{\"reason\":\"x\"}")).isEqualTo(403);
    assertThat(status(who("ADMIN"), HttpMethod.GET, "/FMB/years/" + y.getId() + "/checks", null)).isEqualTo(403);
    assertThat(status(who("ADMIN"), HttpMethod.GET, "/FMB/checks/due", null)).isEqualTo(403);
    assertThat(checks.findById(id).orElseThrow().getStatus()).isEqualTo(Status.HELD);
  }

  /* ------------------------------------------------------------------ held checks and balances */

  @Test
  void aHeldCheckIsShownBesideTheBalanceButIsNotMoneyReceived() throws Exception {
    FinanceYear y = year(FinanceYear.Status.OPEN);
    Person admin = who("SUPER_ADMIN");
    Person family = data.person(true);
    takhmeen(admin, y, family, 1, 786);
    hold(admin, y, family, check(today.plusDays(20), "401", "400"), check(today.plusDays(50), "402", "386"));

    JsonNode r = row(admin, y, family);
    assertThat(r.get("balance").asDouble()).isEqualTo(786.0);
    assertThat(r.get("takhmeenPaid").asDouble()).isEqualTo(0.0);
    assertThat(r.get("status").asText()).isEqualTo("UNPAID");
    assertThat(r.get("checksHeld").asDouble()).isEqualTo(786.0);
    JsonNode totals = read(admin, "/FMB/years/" + y.getId() + "/families").get("totals");
    assertThat(totals.get("collected").asDouble()).isEqualTo(0.0);
    assertThat(totals.get("checksHeld").asDouble()).isEqualTo(786.0);

    JsonNode account = read(admin, "/FMB/years/" + y.getId() + "/families/" + family.getId());
    assertThat(account.get("checks")).hasSize(2);
    assertThat(account.get("checks").get(0).get("checkNumber").asText()).isEqualTo("401");
    assertThat(account.get("payments")).isEmpty();
  }

  @Test
  void theDueCountHoldsOnlyChecksWhoseDateHasCome() throws Exception {
    FinanceYear y = year(FinanceYear.Status.OPEN);
    Person treasurer = who("FMB_TREASURER");
    Person family = data.person(true);
    hold(treasurer, y, family, check(today.minusDays(3), "501", "100"), check(today, "502", "150"), check(today.plusDays(1), "503", "200"));

    JsonNode due = read(treasurer, "/FMB/checks/due?on=" + today);
    assertThat(due.get("count").asInt()).isEqualTo(2);
    assertThat(due.get("amount").asDouble()).isEqualTo(250.0);
    assertThat(read(treasurer, "/FMB/checks/due?on=" + today.plusDays(1)).get("count").asInt()).isEqualTo(3);
  }

  @Test
  void theSameCheckNumberCannotBeRecordedTwiceForAFamily() throws Exception {
    FinanceYear y = year(FinanceYear.Status.OPEN);
    Person treasurer = who("FMB_TREASURER");
    Person family = data.person(true);
    String path = "/FMB/years/" + y.getId() + "/checks";
    hold(treasurer, y, family, check(today.plusDays(10), "601", "100"));
    assertThat(status(treasurer, HttpMethod.POST, path, checksFor(family, check(today.plusDays(40), "601", "100")))).isEqualTo(409);
    assertThat(status(treasurer, HttpMethod.POST, path,
        checksFor(family, check(today.plusDays(40), "602", "100"), check(today.plusDays(70), "602", "100")))).isEqualTo(409);
    assertThat(checks.findByYearIdOrderByCheckDateAscIdAsc(y.getId())).hasSize(1);
    // Another family may well have a check with the same number.
    assertThat(status(treasurer, HttpMethod.POST, path, checksFor(data.person(true), check(today.plusDays(40), "601", "100")))).isEqualTo(200);
  }

  @Test
  void checksCannotBeRecordedInAYearThatIsNotOpen() throws Exception {
    FinanceYear y = year(FinanceYear.Status.CLOSED);
    assertThat(status(who("FMB_TREASURER"), HttpMethod.POST, "/FMB/years/" + y.getId() + "/checks",
        checksFor(data.person(true), check(today.plusDays(10), "651", "100")))).isEqualTo(409);
  }

  /* ------------------------------------------------------------------ depositing */

  @Test
  void depositingACheckRecordsThePayment() throws Exception {
    FinanceYear y = year(FinanceYear.Status.OPEN);
    Person admin = who("SUPER_ADMIN");
    Person family = data.person(true);
    takhmeen(admin, y, family, 1, 786);
    Long id = hold(admin, y, family, check(today, "701", "400")).get(0);

    assertThat(status(admin, HttpMethod.POST, "/FMB/checks/deposit", ids(id))).isEqualTo(200);

    JsonNode r = row(admin, y, family);
    assertThat(r.get("takhmeenPaid").asDouble()).isEqualTo(400.0);
    assertThat(r.get("balance").asDouble()).isEqualTo(386.0);
    assertThat(r.get("checksHeld").asDouble()).isEqualTo(0.0);
    assertThat(r.get("status").asText()).isEqualTo("PART_PAID");
    JsonNode account = read(admin, "/FMB/years/" + y.getId() + "/families/" + family.getId());
    JsonNode payment = account.get("payments").get(0);
    assertThat(payment.get("method").asText()).isEqualTo("CHECK");
    assertThat(payment.get("reference").asText()).isEqualTo("701");
    assertThat(payment.get("fromCheck").asBoolean()).isTrue();
    assertThat(account.get("checks").get(0).get("status").asText()).isEqualTo("DEPOSITED");
    assertThat(read(admin, "/FMB/checks/due?on=" + today).get("count").asInt()).isEqualTo(0);
    // Depositing it again must not record the money twice.
    assertThat(status(admin, HttpMethod.POST, "/FMB/checks/deposit", ids(id))).isEqualTo(409);
    assertThat(payments.findByYearId(y.getId())).hasSize(1);
  }

  @Test
  void aCheckCannotBeDepositedBeforeItsDateAndABatchIsAllOrNothing() throws Exception {
    FinanceYear y = year(FinanceYear.Status.OPEN);
    Person treasurer = who("FMB_TREASURER");
    Person family = data.person(true);
    List<Long> held = hold(treasurer, y, family, check(today, "801", "100"), check(today.plusDays(30), "802", "100"));

    assertThat(status(treasurer, HttpMethod.POST, "/FMB/checks/deposit", ids(held.get(1)))).isEqualTo(409);
    assertThat(status(treasurer, HttpMethod.POST, "/FMB/checks/deposit", ids(held.get(0), held.get(1)))).isEqualTo(409);
    assertThat(payments.findByYearId(y.getId())).isEmpty();
    assertThat(checks.findById(held.get(0)).orElseThrow().getStatus()).isEqualTo(Status.HELD);
  }

  @Test
  void aReturnedCheckVoidsThePaymentSoTheBalanceIsDueAgain() throws Exception {
    FinanceYear y = year(FinanceYear.Status.OPEN);
    Person admin = who("SUPER_ADMIN");
    Person family = data.person(true);
    takhmeen(admin, y, family, 1, 786);
    Long id = hold(admin, y, family, check(today, "901", "786")).get(0);
    call(admin, HttpMethod.POST, "/FMB/checks/deposit", ids(id));
    assertThat(row(admin, y, family).get("status").asText()).isEqualTo("PAID");

    assertThat(status(admin, HttpMethod.POST, "/FMB/checks/" + id + "/return", "{\"reason\":\"Insufficient funds\"}")).isEqualTo(200);

    JsonNode r = row(admin, y, family);
    assertThat(r.get("balance").asDouble()).isEqualTo(786.0);
    assertThat(r.get("checksHeld").asDouble()).isEqualTo(0.0);
    FinancePayment p = payments.findByYearId(y.getId()).get(0);
    assertThat(p.isVoided()).isTrue();
    assertThat(p.getVoidReason()).isEqualTo("Check returned by the bank. Insufficient funds");
    assertThat(checks.findById(id).orElseThrow().getStatus()).isEqualTo(Status.RETURNED);
    // A returned check is finished: it cannot be deposited or returned again.
    assertThat(status(admin, HttpMethod.POST, "/FMB/checks/deposit", ids(id))).isEqualTo(409);
    assertThat(status(admin, HttpMethod.POST, "/FMB/checks/" + id + "/return", "{}")).isEqualTo(409);
  }

  @Test
  void aCheckMarkedDepositedByMistakeCanBePutBack() throws Exception {
    FinanceYear y = year(FinanceYear.Status.OPEN);
    Person treasurer = who("FMB_TREASURER");
    Person family = data.person(true);
    Long id = hold(treasurer, y, family, check(today, "1001", "300")).get(0);
    call(treasurer, HttpMethod.POST, "/FMB/checks/deposit", ids(id));

    assertThat(status(treasurer, HttpMethod.POST, "/FMB/checks/" + id + "/reopen", null)).isEqualTo(200);

    assertThat(checks.findById(id).orElseThrow().getStatus()).isEqualTo(Status.HELD);
    assertThat(payments.findByYearId(y.getId()).get(0).isVoided()).isTrue();
    assertThat(row(treasurer, y, family).get("checksHeld").asDouble()).isEqualTo(300.0);
    // And it can be deposited again, as a new payment.
    assertThat(status(treasurer, HttpMethod.POST, "/FMB/checks/deposit", ids(id))).isEqualTo(200);
    assertThat(payments.findByYearId(y.getId()).stream().filter(p -> !p.isVoided())).hasSize(1);
  }

  @Test
  void aPaymentThatCameFromACheckCannotBeVoidedOnItsOwn() throws Exception {
    FinanceYear y = year(FinanceYear.Status.OPEN);
    Person treasurer = who("FMB_TREASURER");
    Long id = hold(treasurer, y, data.person(true), check(today, "1101", "300")).get(0);
    call(treasurer, HttpMethod.POST, "/FMB/checks/deposit", ids(id));
    Long paymentId = payments.findByYearId(y.getId()).get(0).getId();

    assertThat(status(treasurer, HttpMethod.POST, "/FMB/payments/" + paymentId + "/void", "{\"reason\":\"wrong\"}")).isEqualTo(409);
    assertThat(payments.findById(paymentId).orElseThrow().isVoided()).isFalse();
  }

  @Test
  void cancellingNeedsAReasonAndACancelledCheckIsFinished() throws Exception {
    FinanceYear y = year(FinanceYear.Status.OPEN);
    Person treasurer = who("FMB_TREASURER");
    Person family = data.person(true);
    Long id = hold(treasurer, y, family, check(today, "1201", "300")).get(0);

    assertThat(status(treasurer, HttpMethod.POST, "/FMB/checks/" + id + "/cancel", "{\"reason\":\" \"}")).isEqualTo(400);
    assertThat(status(treasurer, HttpMethod.POST, "/FMB/checks/" + id + "/cancel", "{\"reason\":\"Replaced by Zelle\"}")).isEqualTo(200);

    assertThat(checks.findById(id).orElseThrow().getStatus()).isEqualTo(Status.CANCELLED);
    assertThat(row(treasurer, y, family).get("checksHeld").asDouble()).isEqualTo(0.0);
    assertThat(status(treasurer, HttpMethod.POST, "/FMB/checks/deposit", ids(id))).isEqualTo(409);
    assertThat(read(treasurer, "/FMB/checks/due?on=" + today).get("count").asInt()).isEqualTo(0);
    // The number is free again, for the replacement check.
    assertThat(status(treasurer, HttpMethod.POST, "/FMB/years/" + y.getId() + "/checks",
        checksFor(family, check(today.plusDays(5), "1201", "300")))).isEqualTo(200);
  }

  @Test
  void takhmeenCannotBeRemovedWhileChecksAreHeldForIt() throws Exception {
    FinanceYear y = year(FinanceYear.Status.OPEN);
    Person admin = who("SUPER_ADMIN");
    Person family = data.person(true);
    takhmeen(admin, y, family, 1, 786);
    hold(admin, y, family, check(today.plusDays(10), "1301", "786"));
    assertThat(status(admin, HttpMethod.DELETE, "/FMB/years/" + y.getId() + "/families/" + family.getId() + "/pledges/TAKHMEEN", null))
        .isEqualTo(409);
  }

  /* ------------------------------------------------------------------ reminders */

  @Test
  void aFamilyWhoseChecksCoverTheBalanceIsNotOnTheReminderList() throws Exception {
    FinanceYear y = year(FinanceYear.Status.OPEN);
    Person admin = who("SUPER_ADMIN");
    Person covered = data.person(true);
    Person partly = data.person(true);
    takhmeen(admin, y, covered, 1, 786);
    takhmeen(admin, y, partly, 1, 786);
    hold(admin, y, covered, check(today.plusDays(10), "1401", "786"));
    hold(admin, y, partly, check(today.plusDays(10), "1402", "300"));

    JsonNode families = read(admin, "/FMB/years/" + y.getId() + "/reminders/preview").get("families");
    assertThat(families).noneMatch(f -> f.get("personId").asLong() == covered.getId());
    JsonNode row = null;
    for (JsonNode f : families) if (f.get("personId").asLong() == partly.getId()) row = f;
    assertThat(row).isNotNull();
    assertThat(row.get("due").asDouble()).isEqualTo(786.0);
    assertThat(row.get("checksHeld").asDouble()).isEqualTo(300.0);
  }
}
