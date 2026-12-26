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

import com.acme.rsvp.model.Person;
import com.acme.rsvp.repository.PersonRepository;
import com.acme.rsvp.support.PostgresIntegrationTest;
import com.acme.rsvp.support.TestData;

/** Who can reach FMB figures, and the takhmeen rules. Everything goes through the real HTTP layer. */
class FinanceTest extends PostgresIntegrationTest {

  @Autowired MockMvc mvc;
  @Autowired TestData data;
  @Autowired PersonRepository persons;
  @Autowired FinanceDepartmentRepository departments;
  @Autowired FinanceYearRepository years;
  @Autowired FinancePledgeRepository pledges;
  @Autowired JdbcTemplate jdbc;

  /** A person with these roles who has changed their password, as finance requires. */
  private Person who(String... roles) {
    Person p = data.person(true, roles);
    p.setPasswordChangedAt(Instant.now());
    return persons.saveAndFlush(p);
  }

  private FinanceYear year(String label, LocalDate start, FinanceYear.Status status) {
    FinanceYear y = new FinanceYear();
    y.setDepartment(departments.findByCode("FMB").orElseThrow());
    y.setLabel(label);
    y.setStartsOn(start);
    y.setEndsOn(start.plusYears(1).minusDays(1));
    y.setFirstUnitRate(new BigDecimal("786.00"));
    y.setMultiUnitRate(new BigDecimal("553.00"));
    y.setStatus(status);
    return years.saveAndFlush(y);
  }

  private FinanceYear openYear() {
    return year("T-OPEN", LocalDate.of(2027, 3, 10), FinanceYear.Status.OPEN);
  }

  private MockHttpServletResponse call(Person actor, HttpMethod method, String path, String json) throws Exception {
    var req = request(method, "/api/finance" + path).cookie(data.session(actor));
    if (json != null) req.contentType(MediaType.APPLICATION_JSON).content(json);
    return mvc.perform(req).andReturn().getResponse();
  }

  private int status(Person actor, HttpMethod method, String path, String json) throws Exception {
    return call(actor, method, path, json).getStatus();
  }

  private String pledgePath(FinanceYear y, Person family, String kind) {
    return "/FMB/years/" + y.getId() + "/families/" + family.getId() + "/pledges/" + kind;
  }

  private BigDecimal savedAmount(FinanceYear y, Person family, FinancePledge.Kind kind) {
    return pledges.findByYearIdAndPersonIdAndKind(y.getId(), family.getId(), kind).orElseThrow().getAmount();
  }

  /* ------------------------------------------------------------------ who gets in */

  @Test
  void anAdminCannotSeeAnyFinance() throws Exception {
    Person admin = who("ADMIN");
    FinanceYear y = openYear();
    assertThat(status(admin, HttpMethod.GET, "/departments", null)).isEqualTo(403);
    assertThat(status(admin, HttpMethod.GET, "/FMB/years", null)).isEqualTo(403);
    assertThat(status(admin, HttpMethod.GET, "/FMB/years/" + y.getId() + "/families", null)).isEqualTo(403);
    assertThat(status(admin, HttpMethod.GET, "/FMB/audit", null)).isEqualTo(403);
  }

  @Test
  void coordinatorsAndMembersCannotSeeFinance() throws Exception {
    FinanceYear y = openYear();
    for (String role : new String[] {"USER", "SUPER_USER", "NIYAZ_COORDINATOR", "THAALI_COORDINATOR",
        "WEBINAR_COORDINATOR"}) {
      assertThat(status(who(role), HttpMethod.GET, "/FMB/years/" + y.getId() + "/families", null))
          .as(role).isEqualTo(403);
    }
  }

  @Test
  void janabAndTheTreasurerCanBothRead() throws Exception {
    FinanceYear y = openYear();
    for (String role : new String[] {"FMB_TAKHMEEN", "FMB_TREASURER", "SUPER_ADMIN"}) {
      assertThat(status(who(role), HttpMethod.GET, "/FMB/years/" + y.getId() + "/families", null))
          .as(role).isEqualTo(200);
    }
  }

  @Test
  void onlyJanabAndTheSuperAdminRecordTakhmeen() throws Exception {
    FinanceYear y = openYear();
    Person family = data.person(true);
    String body = "{\"units\":3,\"amount\":1659}";
    assertThat(status(who("FMB_TREASURER"), HttpMethod.PUT, pledgePath(y, family, "TAKHMEEN"), body)).isEqualTo(403);
    assertThat(pledges.findByYearId(y.getId())).isEmpty();
    assertThat(status(who("FMB_TAKHMEEN"), HttpMethod.PUT, pledgePath(y, family, "TAKHMEEN"), body)).isEqualTo(200);
    assertThat(status(who("SUPER_ADMIN"), HttpMethod.PUT, pledgePath(y, family, "TAKHMEEN"), body)).isEqualTo(200);
  }

  @Test
  void onlyTheSuperAdminSetsUpYearsImportsAndReadsTheAudit() throws Exception {
    FinanceYear y = openYear();
    String newYear = "{\"label\":\"T-NEW\",\"startsOn\":\"2028-02-28\",\"endsOn\":\"2029-02-15\","
        + "\"firstUnitRate\":786,\"multiUnitRate\":553}";
    for (String role : new String[] {"FMB_TAKHMEEN", "FMB_TREASURER"}) {
      Person p = who(role);
      assertThat(status(p, HttpMethod.POST, "/FMB/years", newYear)).as(role).isEqualTo(403);
      assertThat(status(p, HttpMethod.POST, "/FMB/years/" + y.getId() + "/close", null)).as(role).isEqualTo(403);
      assertThat(status(p, HttpMethod.POST, "/FMB/years/" + y.getId() + "/import", "{\"rows\":[]}")).as(role).isEqualTo(403);
      assertThat(status(p, HttpMethod.GET, "/FMB/audit", null)).as(role).isEqualTo(403);
    }
    Person superAdmin = who("SUPER_ADMIN");
    assertThat(status(superAdmin, HttpMethod.POST, "/FMB/years", newYear)).isEqualTo(200);
    assertThat(status(superAdmin, HttpMethod.GET, "/FMB/audit", null)).isEqualTo(200);
  }

  @Test
  void aRoleForAnotherDepartmentOpensNothingInFmb() throws Exception {
    jdbc.update("insert into roles (name, description, protected_role) values ('TEST_SABEEL_TREASURER','t',true)");
    jdbc.update("insert into finance_departments (code, name, pledge_role, collect_role, umoor_id) "
        + "select 'TSABEEL','Test Sabeel','TEST_SABEEL_PLEDGE','TEST_SABEEL_TREASURER', min(id) from finance_umoors");
    FinanceYear y = openYear();
    Person sabeel = who("TEST_SABEEL_TREASURER");
    // The URL rule lists FMB roles only, so this role does not even reach the service.
    assertThat(status(sabeel, HttpMethod.GET, "/FMB/years/" + y.getId() + "/families", null)).isEqualTo(403);
    // And an FMB role is refused by the service for the other department.
    assertThat(status(who("FMB_TREASURER"), HttpMethod.GET, "/TSABEEL/years", null)).isEqualTo(403);
    assertThat(status(who("SUPER_ADMIN"), HttpMethod.GET, "/TSABEEL/years", null)).isEqualTo(200);
  }

  @Test
  void financeStaysShutUntilThePasswordHasBeenChanged() throws Exception {
    FinanceYear y = openYear();
    for (String role : new String[] {"FMB_TAKHMEEN", "FMB_TREASURER", "SUPER_ADMIN"}) {
      Person onDefaultPassword = data.person(true, role);
      MockHttpServletResponse r = call(onDefaultPassword, HttpMethod.GET, "/FMB/years/" + y.getId() + "/families", null);
      assertThat(r.getStatus()).as(role).isEqualTo(403);
      assertThat(r.getContentAsString()).as(role).contains("Change your password");
    }
  }

  /* ------------------------------------------------------------------ the unit rule */

  @Test
  void oneUnitIsTheFirstRateAndMoreUnitsAreTheMultiRateEach() {
    FinanceYear y = openYear();
    assertThat(FinanceService.calculate(y, new BigDecimal("1"))).isEqualByComparingTo("786");
    assertThat(FinanceService.calculate(y, new BigDecimal("2"))).isEqualByComparingTo("1106");
    assertThat(FinanceService.calculate(y, new BigDecimal("3.00"))).isEqualByComparingTo("1659");
    assertThat(FinanceService.calculate(y, new BigDecimal("11"))).isEqualByComparingTo("6083");
  }

  @Test
  void theRuleDoesNotApplyToFractionsOrNoUnits() {
    FinanceYear y = openYear();
    assertThat(FinanceService.calculate(y, null)).isNull();
    assertThat(FinanceService.calculate(y, new BigDecimal("0.5"))).isNull();
    assertThat(FinanceService.calculate(y, new BigDecimal("2.5"))).isNull();
    assertThat(FinanceService.calculate(y, BigDecimal.ZERO)).isNull();
  }

  @Test
  void anAmountThatFollowsTheRuleNeedsNoReason() throws Exception {
    FinanceYear y = openYear();
    Person janab = who("FMB_TAKHMEEN");
    Person family = data.person(true);
    assertThat(status(janab, HttpMethod.PUT, pledgePath(y, family, "TAKHMEEN"), "{\"units\":1,\"amount\":786}")).isEqualTo(200);
    assertThat(savedAmount(y, family, FinancePledge.Kind.TAKHMEEN)).isEqualByComparingTo("786");
    // Doing it again changes the same record.
    assertThat(status(janab, HttpMethod.PUT, pledgePath(y, family, "TAKHMEEN"), "{\"units\":2,\"amount\":1106}")).isEqualTo(200);
    assertThat(pledges.findByYearId(y.getId())).hasSize(1);
    assertThat(savedAmount(y, family, FinancePledge.Kind.TAKHMEEN)).isEqualByComparingTo("1106");
  }

  @Test
  void aDifferentAmountNeedsAReason() throws Exception {
    FinanceYear y = openYear();
    Person janab = who("FMB_TAKHMEEN");
    Person family = data.person(true);
    String path = pledgePath(y, family, "TAKHMEEN");
    // Below the minimum, a half unit, and no units at all: each refused without a reason.
    assertThat(status(janab, HttpMethod.PUT, path, "{\"units\":1,\"amount\":553}")).isEqualTo(400);
    assertThat(status(janab, HttpMethod.PUT, path, "{\"units\":0.5,\"amount\":276}")).isEqualTo(400);
    assertThat(status(janab, HttpMethod.PUT, path, "{\"amount\":500}")).isEqualTo(400);
    assertThat(pledges.findByYearId(y.getId())).isEmpty();

    assertThat(status(janab, HttpMethod.PUT, path,
        "{\"amount\":500,\"overrideReason\":\"As agreed with the family\"}")).isEqualTo(200);
    FinancePledge p = pledges.findByYearIdAndPersonIdAndKind(y.getId(), family.getId(), FinancePledge.Kind.TAKHMEEN).orElseThrow();
    assertThat(p.getAmount()).isEqualByComparingTo("500");
    assertThat(p.getUnits()).isNull();
    assertThat(p.getOverrideReason()).isEqualTo("As agreed with the family");
  }

  @Test
  void zabihatTakesAnyAmountWithoutAReason() throws Exception {
    FinanceYear y = openYear();
    Person janab = who("FMB_TAKHMEEN");
    Person family = data.person(true);
    assertThat(status(janab, HttpMethod.PUT, pledgePath(y, family, "ZABIHAT"), "{\"amount\":61}")).isEqualTo(200);
    assertThat(savedAmount(y, family, FinancePledge.Kind.ZABIHAT)).isEqualByComparingTo("61");
    assertThat(status(janab, HttpMethod.PUT, pledgePath(y, family, "ZABIHAT"), "{\"amount\":-1}")).isEqualTo(400);
  }

  @Test
  void takhmeenCanOnlyBeChangedWhileTheYearIsOpen() throws Exception {
    Person janab = who("FMB_TAKHMEEN");
    Person family = data.person(true);
    FinanceYear draft = year("T-DRAFT", LocalDate.of(2029, 2, 1), FinanceYear.Status.DRAFT);
    FinanceYear closed = year("T-CLOSED", LocalDate.of(2025, 4, 1), FinanceYear.Status.CLOSED);
    String body = "{\"units\":1,\"amount\":786}";
    assertThat(status(janab, HttpMethod.PUT, pledgePath(draft, family, "TAKHMEEN"), body)).isEqualTo(409);
    assertThat(status(janab, HttpMethod.PUT, pledgePath(closed, family, "TAKHMEEN"), body)).isEqualTo(409);
  }

  @Test
  void aTakhmeenCanBeRemoved() throws Exception {
    FinanceYear y = openYear();
    Person janab = who("FMB_TAKHMEEN");
    Person family = data.person(true);
    status(janab, HttpMethod.PUT, pledgePath(y, family, "TAKHMEEN"), "{\"units\":1,\"amount\":786}");
    assertThat(status(who("FMB_TREASURER"), HttpMethod.DELETE, pledgePath(y, family, "TAKHMEEN"), null)).isEqualTo(403);
    assertThat(status(janab, HttpMethod.DELETE, pledgePath(y, family, "TAKHMEEN"), null)).isEqualTo(200);
    assertThat(pledges.findByYearId(y.getId())).isEmpty();
  }

  /* ------------------------------------------------------------------ the list */

  @Test
  void theListShowsEveryHeadOfFamilyWithLastYearsFigure() throws Exception {
    FinanceYear last = year("T-LAST", LocalDate.of(2026, 3, 20), FinanceYear.Status.OPEN);
    FinanceYear y = openYear();
    Person janab = who("FMB_TAKHMEEN");
    Person done = data.person(true);
    Person notDone = data.person(true);
    Person notHof = data.person(false);
    status(janab, HttpMethod.PUT, pledgePath(last, done, "TAKHMEEN"), "{\"units\":2,\"amount\":1106}");
    status(janab, HttpMethod.PUT, pledgePath(y, done, "TAKHMEEN"), "{\"units\":3,\"amount\":1659}");

    String json = call(janab, HttpMethod.GET, "/FMB/years/" + y.getId() + "/families", null).getContentAsString();
    var root = new com.fasterxml.jackson.databind.ObjectMapper().readTree(json);
    assertThat(root.get("previousYearLabel").asText()).isEqualTo("T-LAST");
    assertThat(root.get("totals").get("done").asInt()).isEqualTo(1);
    assertThat(root.get("totals").get("takhmeenTotal").decimalValue()).isEqualByComparingTo("1659");

    com.fasterxml.jackson.databind.JsonNode doneRow = null;
    com.fasterxml.jackson.databind.JsonNode notDoneRow = null;
    boolean sawNonHof = false;
    for (var row : root.get("families")) {
      long id = row.get("personId").asLong();
      if (id == done.getId()) doneRow = row;
      if (id == notDone.getId()) notDoneRow = row;
      if (id == notHof.getId()) sawNonHof = true;
    }
    assertThat(sawNonHof).isFalse();
    assertThat(doneRow.get("status").asText()).isEqualTo("UNPAID");
    assertThat(doneRow.get("takhmeen").get("amount").decimalValue()).isEqualByComparingTo("1659");
    assertThat(doneRow.get("lastYearTakhmeen").get("amount").decimalValue()).isEqualByComparingTo("1106");
    assertThat(notDoneRow.get("status").asText()).isEqualTo("NOT_DONE");
    assertThat(notDoneRow.get("takhmeen").isNull()).isTrue();
  }

  /* ------------------------------------------------------------------ import and audit */

  @Test
  void importCanBeRunAgainAndNeverOverwritesHandEntries() throws Exception {
    FinanceYear y = openYear();
    Person superAdmin = who("SUPER_ADMIN");
    Person janab = who("FMB_TAKHMEEN");
    Person a = data.person(true);
    Person b = data.person(true);
    String rows = "{\"rows\":["
        + "{\"itsNumber\":\"" + a.getItsNumber() + "\",\"units\":3,\"amount\":1659,\"zabihatAmount\":53},"
        + "{\"itsNumber\":\"" + b.getItsNumber() + "\",\"units\":0.5,\"amount\":253},"
        + "{\"itsNumber\":\"00000001\",\"units\":1,\"amount\":786}]}";
    String path = "/FMB/years/" + y.getId() + "/import";

    var first = new com.fasterxml.jackson.databind.ObjectMapper()
        .readTree(call(superAdmin, HttpMethod.POST, path, rows).getContentAsString());
    assertThat(first.get("takhmeenSaved").asInt()).isEqualTo(2);
    assertThat(first.get("zabihatSaved").asInt()).isEqualTo(1);
    assertThat(first.get("unknownIts").get(0).asText()).isEqualTo("00000001");
    assertThat(savedAmount(y, b, FinancePledge.Kind.TAKHMEEN)).isEqualByComparingTo("253");

    // Janab then corrects one family by hand.
    status(janab, HttpMethod.PUT, pledgePath(y, a, "TAKHMEEN"), "{\"units\":4,\"amount\":2212}");

    var second = new com.fasterxml.jackson.databind.ObjectMapper()
        .readTree(call(superAdmin, HttpMethod.POST, path, rows).getContentAsString());
    assertThat(second.get("skippedHandEntered").asInt()).isEqualTo(1);
    assertThat(savedAmount(y, a, FinancePledge.Kind.TAKHMEEN)).isEqualByComparingTo("2212");
    assertThat(pledges.findByYearId(y.getId())).hasSize(3);
  }

  @Test
  void everyChangeIsWrittenToTheAuditTrail() throws Exception {
    FinanceYear y = openYear();
    Person janab = who("FMB_TAKHMEEN");
    Person family = data.person(true);
    status(janab, HttpMethod.PUT, pledgePath(y, family, "TAKHMEEN"), "{\"units\":1,\"amount\":786}");
    status(janab, HttpMethod.PUT, pledgePath(y, family, "TAKHMEEN"), "{\"units\":2,\"amount\":1106}");
    status(janab, HttpMethod.DELETE, pledgePath(y, family, "TAKHMEEN"), null);
    assertThat(jdbc.queryForList(
        "select action from finance_audit_log where entity = 'PLEDGE' and actor_id = ? order by id",
        String.class, janab.getId())).containsExactly("CREATE", "UPDATE", "DELETE");
  }
}
