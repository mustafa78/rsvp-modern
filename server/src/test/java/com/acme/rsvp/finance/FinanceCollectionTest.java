package com.acme.rsvp.finance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import com.acme.rsvp.model.Person;
import com.acme.rsvp.repository.PersonRepository;
import com.acme.rsvp.support.PostgresIntegrationTest;
import com.acme.rsvp.support.TestData;

/** Payments, balances, one-off contributions and the summary. Everything goes through the real HTTP layer. */
class FinanceCollectionTest extends PostgresIntegrationTest {

  @Autowired MockMvc mvc;
  @Autowired TestData data;
  @Autowired PersonRepository persons;
  @Autowired FinanceDepartmentRepository departments;
  @Autowired FinanceYearRepository years;
  @Autowired FinancePaymentRepository payments;
  @Autowired FinanceContributionRepository contributions;
  @Autowired JdbcTemplate jdbc;
  private final ObjectMapper json = new ObjectMapper();

  private Person who(String... roles) {
    Person p = data.person(true, roles);
    p.setPasswordChangedAt(Instant.now());
    return persons.saveAndFlush(p);
  }

  private FinanceYear year(FinanceYear.Status status) {
    FinanceYear y = new FinanceYear();
    y.setDepartment(departments.findByCode("FMB").orElseThrow());
    y.setLabel("C-" + status);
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

  private String payment(Person family, String lines) {
    return "{\"personId\":" + family.getId() + ",\"paidOn\":\"" + LocalDate.now() + "\",\"method\":\"CHECK\","
        + "\"reference\":\"1042\",\"lines\":[" + lines + "]}";
  }

  private String line(String kind, String amount) {
    return "{\"kind\":\"" + kind + "\",\"amount\":" + amount + "}";
  }

  private JsonNode row(Person reader, FinanceYear y, Person family) throws Exception {
    for (JsonNode r : read(reader, "/FMB/years/" + y.getId() + "/families").get("families")) {
      if (r.get("personId").asLong() == family.getId()) return r;
    }
    throw new AssertionError("family not in the list");
  }

  private Long fatehaTypeId(Person reader) throws Exception {
    for (JsonNode t : read(reader, "/FMB/contribution-types")) {
      if (t.get("code").asText().equals("FATEHA_THAALI_3")) return t.get("id").asLong();
    }
    throw new AssertionError("type not seeded");
  }

  /* ------------------------------------------------------------------ who may do what */

  @Test
  void onlyTheTreasurerAndTheSuperAdminRecordPayments() throws Exception {
    FinanceYear y = year(FinanceYear.Status.OPEN);
    Person family = data.person(true);
    String path = "/FMB/years/" + y.getId() + "/payments";
    String body = payment(family, line("TAKHMEEN", "500"));
    assertThat(status(who("FMB_TAKHMEEN"), HttpMethod.POST, path, body)).isEqualTo(403);
    assertThat(status(who("ADMIN"), HttpMethod.POST, path, body)).isEqualTo(403);
    assertThat(payments.findByYearId(y.getId())).isEmpty();
    assertThat(status(who("FMB_TREASURER"), HttpMethod.POST, path, body)).isEqualTo(200);
    assertThat(status(who("SUPER_ADMIN"), HttpMethod.POST, path, body)).isEqualTo(200);
  }

  @Test
  void janabCanReadPaymentsButNotVoidThemOrRecordContributions() throws Exception {
    FinanceYear y = year(FinanceYear.Status.OPEN);
    Person janab = who("FMB_TAKHMEEN");
    Person treasurer = who("FMB_TREASURER");
    Person family = data.person(true);
    call(treasurer, HttpMethod.POST, "/FMB/years/" + y.getId() + "/payments", payment(family, line("TAKHMEEN", "500")));
    Long paymentId = payments.findByYearId(y.getId()).get(0).getId();

    assertThat(status(janab, HttpMethod.GET, "/FMB/years/" + y.getId() + "/families/" + family.getId(), null)).isEqualTo(200);
    assertThat(status(janab, HttpMethod.GET, "/FMB/years/" + y.getId() + "/summary", null)).isEqualTo(200);
    assertThat(status(janab, HttpMethod.GET, "/FMB/years/" + y.getId() + "/contributions", null)).isEqualTo(200);
    assertThat(status(janab, HttpMethod.POST, "/FMB/payments/" + paymentId + "/void", "{\"reason\":\"x\"}")).isEqualTo(403);
    assertThat(status(janab, HttpMethod.POST, "/FMB/years/" + y.getId() + "/contributions",
        "{\"typeId\":" + fatehaTypeId(janab) + ",\"payerName\":\"A Guest\",\"forDate\":\"2027-05-05\",\"amount\":1400}"))
        .isEqualTo(403);
  }

  @Test
  void anAdminCannotSeeAccountsContributionsOrTheSummary() throws Exception {
    FinanceYear y = year(FinanceYear.Status.OPEN);
    Person admin = who("ADMIN");
    Person family = data.person(true);
    assertThat(status(admin, HttpMethod.GET, "/FMB/years/" + y.getId() + "/families/" + family.getId(), null)).isEqualTo(403);
    assertThat(status(admin, HttpMethod.GET, "/FMB/years/" + y.getId() + "/contributions", null)).isEqualTo(403);
    assertThat(status(admin, HttpMethod.GET, "/FMB/years/" + y.getId() + "/summary", null)).isEqualTo(403);
    assertThat(status(admin, HttpMethod.GET, "/FMB/contribution-types", null)).isEqualTo(403);
  }

  /* ------------------------------------------------------------------ balances */

  @Test
  void aBalanceGoesFromUnpaidToPartPaidToPaid() throws Exception {
    FinanceYear y = year(FinanceYear.Status.OPEN);
    Person janab = who("FMB_TAKHMEEN");
    Person treasurer = who("FMB_TREASURER");
    Person family = data.person(true);
    takhmeen(janab, y, family, 3, 1659);
    String path = "/FMB/years/" + y.getId() + "/payments";

    assertThat(row(janab, y, family).get("status").asText()).isEqualTo("UNPAID");
    assertThat(row(janab, y, family).get("balance").decimalValue()).isEqualByComparingTo("1659");

    call(treasurer, HttpMethod.POST, path, payment(family, line("TAKHMEEN", "659")));
    assertThat(row(janab, y, family).get("status").asText()).isEqualTo("PART_PAID");
    assertThat(row(janab, y, family).get("balance").decimalValue()).isEqualByComparingTo("1000");

    call(treasurer, HttpMethod.POST, path, payment(family, line("TAKHMEEN", "1000")));
    assertThat(row(janab, y, family).get("status").asText()).isEqualTo("PAID");
    assertThat(row(janab, y, family).get("balance").decimalValue()).isEqualByComparingTo("0");
  }

  @Test
  void payingMoreThanTheTakhmeenShowsAsACredit() throws Exception {
    FinanceYear y = year(FinanceYear.Status.OPEN);
    Person janab = who("FMB_TAKHMEEN");
    Person treasurer = who("FMB_TREASURER");
    Person family = data.person(true);
    takhmeen(janab, y, family, 1, 786);
    assertThat(status(treasurer, HttpMethod.POST, "/FMB/years/" + y.getId() + "/payments",
        payment(family, line("TAKHMEEN", "800")))).isEqualTo(200);
    assertThat(row(janab, y, family).get("status").asText()).isEqualTo("PAID");
    assertThat(row(janab, y, family).get("balance").decimalValue()).isEqualByComparingTo("-14");
    // A credit for one family is not taken off what the others still owe.
    assertThat(read(janab, "/FMB/years/" + y.getId() + "/families").get("totals").get("outstanding").decimalValue())
        .isEqualByComparingTo("0");
  }

  @Test
  void oneCheckCanCoverTakhmeenAndZabihat() throws Exception {
    FinanceYear y = year(FinanceYear.Status.OPEN);
    Person janab = who("FMB_TAKHMEEN");
    Person treasurer = who("FMB_TREASURER");
    Person family = data.person(true);
    takhmeen(janab, y, family, 2, 1106);
    status(janab, HttpMethod.PUT, "/FMB/years/" + y.getId() + "/families/" + family.getId() + "/pledges/ZABIHAT", "{\"amount\":106}");

    assertThat(status(treasurer, HttpMethod.POST, "/FMB/years/" + y.getId() + "/payments",
        payment(family, line("TAKHMEEN", "1106") + "," + line("ZABIHAT", "106")))).isEqualTo(200);

    JsonNode account = read(treasurer, "/FMB/years/" + y.getId() + "/families/" + family.getId());
    assertThat(account.get("takhmeenBalance").decimalValue()).isEqualByComparingTo("0");
    assertThat(account.get("zabihatBalance").decimalValue()).isEqualByComparingTo("0");
    assertThat(account.get("status").asText()).isEqualTo("PAID");
    assertThat(account.get("payments")).hasSize(2);
    assertThat(account.get("payments").get(0).get("reference").asText()).isEqualTo("1042");
    assertThat(account.get("payments").get(1).get("reference").asText()).isEqualTo("1042");
  }

  @Test
  void aPaymentThatCannotBeSavedInFullIsNotSavedAtAll() throws Exception {
    FinanceYear y = year(FinanceYear.Status.OPEN);
    Person treasurer = who("FMB_TREASURER");
    Person family = data.person(true);
    // The second line names a contribution that does not exist.
    String body = payment(family, line("TAKHMEEN", "500") + ",{\"kind\":\"OTHER\",\"contributionId\":999999,\"amount\":27}");
    assertThat(status(treasurer, HttpMethod.POST, "/FMB/years/" + y.getId() + "/payments", body)).isEqualTo(404);
    assertThat(payments.findByYearId(y.getId())).isEmpty();
  }

  @Test
  void aVoidedPaymentNoLongerCountsButStaysInTheHistory() throws Exception {
    FinanceYear y = year(FinanceYear.Status.OPEN);
    Person janab = who("FMB_TAKHMEEN");
    Person treasurer = who("FMB_TREASURER");
    Person family = data.person(true);
    takhmeen(janab, y, family, 1, 786);
    call(treasurer, HttpMethod.POST, "/FMB/years/" + y.getId() + "/payments", payment(family, line("TAKHMEEN", "786")));
    Long id = payments.findByYearId(y.getId()).get(0).getId();
    String voidPath = "/FMB/payments/" + id + "/void";

    assertThat(status(treasurer, HttpMethod.POST, voidPath, "{\"reason\":\" \"}")).isEqualTo(400);
    assertThat(status(treasurer, HttpMethod.POST, voidPath, "{\"reason\":\"Entered for the wrong family\"}")).isEqualTo(200);
    assertThat(status(treasurer, HttpMethod.POST, voidPath, "{\"reason\":\"Again\"}")).isEqualTo(409);

    assertThat(row(janab, y, family).get("status").asText()).isEqualTo("UNPAID");
    JsonNode account = read(treasurer, "/FMB/years/" + y.getId() + "/families/" + family.getId());
    assertThat(account.get("payments")).hasSize(1);
    assertThat(account.get("payments").get(0).get("voided").asBoolean()).isTrue();
    assertThat(account.get("payments").get(0).get("voidReason").asText()).isEqualTo("Entered for the wrong family");
  }

  @Test
  void paymentsNeedAnAmountAMethodAndAFamily() throws Exception {
    FinanceYear y = year(FinanceYear.Status.OPEN);
    Person treasurer = who("FMB_TREASURER");
    Person family = data.person(true);
    String path = "/FMB/years/" + y.getId() + "/payments";
    assertThat(status(treasurer, HttpMethod.POST, path, payment(family, line("TAKHMEEN", "0")))).isEqualTo(400);
    assertThat(status(treasurer, HttpMethod.POST, path, payment(family, line("TAKHMEEN", "-5")))).isEqualTo(400);
    assertThat(status(treasurer, HttpMethod.POST, path, payment(family, ""))).isEqualTo(400);
    assertThat(status(treasurer, HttpMethod.POST, path,
        payment(family, line("TAKHMEEN", "5")).replace("CHECK", "BARTER"))).isEqualTo(400);
    assertThat(status(treasurer, HttpMethod.POST, path,
        "{\"paidOn\":\"" + LocalDate.now() + "\",\"method\":\"CASH\",\"lines\":[" + line("TAKHMEEN", "5") + "]}")).isEqualTo(400);
    assertThat(status(treasurer, HttpMethod.POST, path,
        payment(family, line("TAKHMEEN", "5")).replace(LocalDate.now().toString(), LocalDate.now().plusDays(30).toString())))
        .isEqualTo(400);
    assertThat(payments.findByYearId(y.getId())).isEmpty();
  }

  @Test
  void paymentsCanOnlyBeRecordedOrVoidedWhileTheYearIsOpen() throws Exception {
    FinanceYear y = year(FinanceYear.Status.OPEN);
    Person treasurer = who("FMB_TREASURER");
    Person family = data.person(true);
    String path = "/FMB/years/" + y.getId() + "/payments";
    call(treasurer, HttpMethod.POST, path, payment(family, line("TAKHMEEN", "100")));
    Long id = payments.findByYearId(y.getId()).get(0).getId();

    y.setStatus(FinanceYear.Status.CLOSED);
    years.saveAndFlush(y);
    assertThat(status(treasurer, HttpMethod.POST, path, payment(family, line("TAKHMEEN", "100")))).isEqualTo(409);
    assertThat(status(treasurer, HttpMethod.POST, "/FMB/payments/" + id + "/void", "{\"reason\":\"x\"}")).isEqualTo(409);
    assertThat(payments.findByYearId(y.getId())).hasSize(1);
  }

  @Test
  void aTakhmeenWithPaymentsCannotBeRemoved() throws Exception {
    FinanceYear y = year(FinanceYear.Status.OPEN);
    Person janab = who("FMB_TAKHMEEN");
    Person treasurer = who("FMB_TREASURER");
    Person family = data.person(true);
    takhmeen(janab, y, family, 1, 786);
    call(treasurer, HttpMethod.POST, "/FMB/years/" + y.getId() + "/payments", payment(family, line("TAKHMEEN", "100")));
    String pledge = "/FMB/years/" + y.getId() + "/families/" + family.getId() + "/pledges/TAKHMEEN";
    assertThat(status(janab, HttpMethod.DELETE, pledge, null)).isEqualTo(409);

    Long id = payments.findByYearId(y.getId()).get(0).getId();
    call(treasurer, HttpMethod.POST, "/FMB/payments/" + id + "/void", "{\"reason\":\"Wrong family\"}");
    assertThat(status(janab, HttpMethod.DELETE, pledge, null)).isEqualTo(200);
  }

  /* ------------------------------------------------------------------ Fateha thaali and hoob */

  @Test
  void theFourContributionTypesAreSeededWithTheirAmounts() throws Exception {
    JsonNode types = read(who("FMB_TREASURER"), "/FMB/contribution-types");
    assertThat(types).hasSize(4);
    java.util.Map<String, BigDecimal> byCode = new java.util.HashMap<>();
    types.forEach(t -> byCode.put(t.get("code").asText(), t.get("suggestedAmount").decimalValue()));
    assertThat(byCode.get("FATEHA_THAALI_3")).isEqualByComparingTo("1400");
    assertThat(byCode.get("FATEHA_THAALI_2")).isEqualByComparingTo("953");
    assertThat(byCode.get("HOOB_FATEHA")).isEqualByComparingTo("27");
    assertThat(byCode.get("HOOB_KHUSHI")).isEqualByComparingTo("53");
  }

  @Test
  void aContributionCanBeForAFamilyOrJustAName() throws Exception {
    FinanceYear y = year(FinanceYear.Status.OPEN);
    Person treasurer = who("FMB_TREASURER");
    Person family = data.person(true);
    Long type = fatehaTypeId(treasurer);
    String path = "/FMB/years/" + y.getId() + "/contributions";

    assertThat(status(treasurer, HttpMethod.POST, path,
        "{\"typeId\":" + type + ",\"forDate\":\"2027-05-05\",\"amount\":1400}")).isEqualTo(400);
    assertThat(status(treasurer, HttpMethod.POST, path,
        "{\"typeId\":" + type + ",\"personId\":" + family.getId() + ",\"forDate\":\"2027-05-05\",\"amount\":1400}")).isEqualTo(200);
    assertThat(status(treasurer, HttpMethod.POST, path,
        "{\"typeId\":" + type + ",\"payerName\":\"A Guest\",\"forDate\":\"2027-05-08\",\"amount\":1400}")).isEqualTo(200);

    JsonNode list = read(treasurer, path);
    assertThat(list).hasSize(2);
    assertThat(list.get(0).get("name").asText()).isEqualTo("A Guest");
    assertThat(list.get(0).get("status").asText()).isEqualTo("UNPAID");
  }

  @Test
  void aContributionIsPaidOffLikeATakhmeen() throws Exception {
    FinanceYear y = year(FinanceYear.Status.OPEN);
    Person treasurer = who("FMB_TREASURER");
    Long type = fatehaTypeId(treasurer);
    String path = "/FMB/years/" + y.getId() + "/contributions";
    call(treasurer, HttpMethod.POST, path, "{\"typeId\":" + type + ",\"payerName\":\"A Guest\",\"forDate\":\"2027-05-08\",\"amount\":1400}");
    Long id = contributions.findByYearIdOrderByForDateDescIdDesc(y.getId()).get(0).getId();

    String pay = "{\"paidOn\":\"" + LocalDate.now() + "\",\"method\":\"ZELLE\",\"lines\":[{\"kind\":\"OTHER\",\"contributionId\":"
        + id + ",\"amount\":400}]}";
    assertThat(status(treasurer, HttpMethod.POST, "/FMB/years/" + y.getId() + "/payments", pay)).isEqualTo(200);
    JsonNode c = read(treasurer, path).get(0);
    assertThat(c.get("status").asText()).isEqualTo("PART_PAID");
    assertThat(c.get("balance").decimalValue()).isEqualByComparingTo("1000");
    assertThat(c.get("payments").get(0).get("payer").asText()).isEqualTo("A Guest");

    // With a payment against it, it cannot be removed.
    assertThat(status(treasurer, HttpMethod.DELETE, "/FMB/contributions/" + id, null)).isEqualTo(409);
    assertThat(contributions.findById(id)).isPresent();
  }

  @Test
  void aContributionWithNoPaymentsCanBeChangedAndRemoved() throws Exception {
    FinanceYear y = year(FinanceYear.Status.OPEN);
    Person treasurer = who("FMB_TREASURER");
    Long type = fatehaTypeId(treasurer);
    call(treasurer, HttpMethod.POST, "/FMB/years/" + y.getId() + "/contributions",
        "{\"typeId\":" + type + ",\"payerName\":\"A Guest\",\"forDate\":\"2027-05-08\",\"amount\":1400}");
    Long id = contributions.findByYearIdOrderByForDateDescIdDesc(y.getId()).get(0).getId();

    assertThat(status(treasurer, HttpMethod.PUT, "/FMB/contributions/" + id,
        "{\"typeId\":" + type + ",\"payerName\":\"A Guest\",\"forDate\":\"2027-05-08\",\"amount\":953}")).isEqualTo(200);
    assertThat(contributions.findById(id).orElseThrow().getAmount()).isEqualByComparingTo("953");
    assertThat(status(treasurer, HttpMethod.DELETE, "/FMB/contributions/" + id, null)).isEqualTo(200);
    assertThat(contributions.findById(id)).isEmpty();
  }

  /* ------------------------------------------------------------------ summary, import, audit */

  @Test
  void theSummaryAddsUpPledgedCollectedAndOutstanding() throws Exception {
    FinanceYear y = year(FinanceYear.Status.OPEN);
    Person janab = who("FMB_TAKHMEEN");
    Person treasurer = who("FMB_TREASURER");
    Person paid = data.person(true);
    Person part = data.person(true);
    Person unpaid = data.person(true);
    takhmeen(janab, y, paid, 1, 786);
    takhmeen(janab, y, part, 2, 1106);
    takhmeen(janab, y, unpaid, 3, 1659);
    String pay = "/FMB/years/" + y.getId() + "/payments";
    call(treasurer, HttpMethod.POST, pay, payment(paid, line("TAKHMEEN", "786")));
    call(treasurer, HttpMethod.POST, pay, payment(part, line("TAKHMEEN", "106")).replace("CHECK", "ZELLE"));
    call(treasurer, HttpMethod.POST, "/FMB/years/" + y.getId() + "/contributions",
        "{\"typeId\":" + fatehaTypeId(treasurer) + ",\"payerName\":\"A Guest\",\"forDate\":\"2027-05-08\",\"amount\":1400}");

    JsonNode s = read(janab, "/FMB/years/" + y.getId() + "/summary");
    assertThat(s.get("takhmeen").get("pledged").decimalValue()).isEqualByComparingTo("3551");
    assertThat(s.get("takhmeen").get("collected").decimalValue()).isEqualByComparingTo("892");
    assertThat(s.get("takhmeen").get("outstanding").decimalValue()).isEqualByComparingTo("2659");
    assertThat(s.get("other").get("pledged").decimalValue()).isEqualByComparingTo("1400");
    assertThat(s.get("total").get("pledged").decimalValue()).isEqualByComparingTo("4951");
    assertThat(s.get("total").get("outstanding").decimalValue()).isEqualByComparingTo("4059");

    java.util.Map<String, Integer> statuses = new java.util.HashMap<>();
    s.get("statuses").forEach(n -> statuses.put(n.get("status").asText(), n.get("families").asInt()));
    assertThat(statuses.get("PAID")).isEqualTo(1);
    assertThat(statuses.get("PART_PAID")).isEqualTo(1);
    assertThat(statuses.get("UNPAID")).isEqualTo(1);

    java.util.Map<String, BigDecimal> methods = new java.util.HashMap<>();
    s.get("byMethod").forEach(n -> methods.put(n.get("method").asText(), n.get("amount").decimalValue()));
    assertThat(methods.get("CHECK")).isEqualByComparingTo("786");
    assertThat(methods.get("ZELLE")).isEqualByComparingTo("106");
    assertThat(methods.get("CASH")).isEqualByComparingTo("0");
  }

  @Test
  void importBringsInWhatWasReceivedAndDoesNotCountItTwice() throws Exception {
    FinanceYear y = year(FinanceYear.Status.OPEN);
    Person superAdmin = who("SUPER_ADMIN");
    Person treasurer = who("FMB_TREASURER");
    Person a = data.person(true);
    Person b = data.person(true);
    String rows = "{\"rows\":["
        + "{\"itsNumber\":\"" + a.getItsNumber() + "\",\"units\":3,\"amount\":1659,\"zabihatAmount\":53,"
        + "\"paidAmount\":1000,\"zabihatPaid\":53,\"paymentMethod\":\"Zelle\"},"
        + "{\"itsNumber\":\"" + b.getItsNumber() + "\",\"units\":1,\"amount\":786,\"paidAmount\":786}]}";
    String path = "/FMB/years/" + y.getId() + "/import";

    JsonNode first = json.readTree(call(superAdmin, HttpMethod.POST, path, rows).getContentAsString());
    assertThat(first.get("paymentsSaved").asInt()).isEqualTo(3);
    assertThat(row(treasurer, y, a).get("balance").decimalValue()).isEqualByComparingTo("659");
    assertThat(row(treasurer, y, b).get("status").asText()).isEqualTo("PAID");

    // Running it again replaces the opening amounts; it does not add to them.
    call(superAdmin, HttpMethod.POST, path, rows);
    assertThat(payments.findByYearId(y.getId())).hasSize(3);
    assertThat(row(treasurer, y, a).get("balance").decimalValue()).isEqualByComparingTo("659");

    // Once the treasurer has recorded a payment by hand, the import leaves that family's payments alone.
    call(treasurer, HttpMethod.POST, "/FMB/years/" + y.getId() + "/payments", payment(a, line("TAKHMEEN", "659")));
    JsonNode third = json.readTree(call(superAdmin, HttpMethod.POST, path, rows).getContentAsString());
    assertThat(third.get("paymentsSkipped").asInt()).isEqualTo(1);
    assertThat(row(treasurer, y, a).get("balance").decimalValue()).isEqualByComparingTo("0");
  }

  @Test
  void paymentsAndVoidsAreWrittenToTheAuditTrail() throws Exception {
    FinanceYear y = year(FinanceYear.Status.OPEN);
    Person treasurer = who("FMB_TREASURER");
    Person family = data.person(true);
    call(treasurer, HttpMethod.POST, "/FMB/years/" + y.getId() + "/payments", payment(family, line("TAKHMEEN", "100")));
    Long id = payments.findByYearId(y.getId()).get(0).getId();
    call(treasurer, HttpMethod.POST, "/FMB/payments/" + id + "/void", "{\"reason\":\"Wrong amount\"}");
    assertThat(jdbc.queryForList(
        "select action from finance_audit_log where entity = 'PAYMENT' and actor_id = ? order by id",
        String.class, treasurer.getId())).containsExactly("CREATE", "VOID");
  }
}
