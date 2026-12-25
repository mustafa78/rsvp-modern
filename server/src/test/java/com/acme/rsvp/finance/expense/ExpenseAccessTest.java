package com.acme.rsvp.finance.expense;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;

import com.acme.rsvp.finance.FinanceAccess;
import com.acme.rsvp.finance.FinanceAccess.Capability;
import com.acme.rsvp.finance.FinanceDepartment;
import com.acme.rsvp.finance.FinanceDepartmentRepository;
import com.acme.rsvp.finance.FinanceYear;
import com.acme.rsvp.finance.FinanceYearRepository;
import com.acme.rsvp.model.Person;
import com.acme.rsvp.repository.PersonRepository;
import com.acme.rsvp.repository.RoleRepository;
import com.acme.rsvp.support.PostgresIntegrationTest;
import com.acme.rsvp.support.TestData;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/** The expense schema seeds, and who may open which fund once expenses exist beside income. */
class ExpenseAccessTest extends PostgresIntegrationTest {

  @Autowired MockMvc mvc;
  @Autowired TestData data;
  @Autowired PersonRepository persons;
  @Autowired FinanceDepartmentRepository departments;
  @Autowired FinanceYearRepository years;
  @Autowired RoleRepository roles;
  @Autowired ExpenseCategoryRepository categories;
  @Autowired FinanceAccess access;
  @Autowired ObjectMapper json;

  /** A person with these roles who has changed their password, as finance requires. */
  private Person who(String... roles) {
    Person p = data.person(true, roles);
    p.setPasswordChangedAt(Instant.now());
    return persons.saveAndFlush(p);
  }

  private FinanceYear fmbYear() {
    FinanceYear y = new FinanceYear();
    y.setDepartment(departments.findByCode("FMB").orElseThrow());
    y.setLabel("T-EXP");
    y.setStartsOn(LocalDate.of(2027, 3, 10));
    y.setEndsOn(LocalDate.of(2028, 2, 27));
    y.setFirstUnitRate(new BigDecimal("100.00"));
    y.setMultiUnitRate(new BigDecimal("80.00"));
    y.setStatus(FinanceYear.Status.OPEN);
    return years.saveAndFlush(y);
  }

  private MockHttpServletResponse call(Person actor, HttpMethod method, String path) throws Exception {
    return mvc.perform(request(method, path).cookie(data.session(actor))).andReturn().getResponse();
  }

  private int status(Person actor, HttpMethod method, String path) throws Exception {
    return call(actor, method, path).getStatus();
  }

  private JsonNode departmentsOf(Person actor) throws Exception {
    MockHttpServletResponse r = call(actor, HttpMethod.GET, "/api/finance/departments");
    assertThat(r.getStatus()).isEqualTo(200);
    return json.readTree(r.getContentAsString());
  }

  private static List<String> codes(JsonNode list) {
    List<String> out = new ArrayList<>();
    list.forEach(n -> out.add(n.get("code").asText()));
    return out;
  }

  @Test
  void migrationSeedsNiyazFundRolesAndCategories() {
    FinanceDepartment niyaz = departments.findByCode("NIYAZ").orElseThrow();
    assertThat(niyaz.getPledgeRole()).isNull();
    assertThat(niyaz.getCollectRole()).isEqualTo("NIYAZ_TREASURER");
    assertThat(niyaz.getSecretaryRole()).isEqualTo("NIYAZ_SECRETARY");
    assertThat(niyaz.getViewerRole()).isEqualTo("FMB_TAKHMEEN");
    assertThat(niyaz.getUmoor().getCode()).isEqualTo("FAIZ_AL_MAWAID");

    FinanceDepartment fmb = departments.findByCode("FMB").orElseThrow();
    assertThat(fmb.getSecretaryRole()).isEqualTo("FMB_SECRETARY");
    assertThat(fmb.getUmoor().getCode()).isEqualTo("FAIZ_AL_MAWAID");

    assertThat(roles.findByName("SHOPPER").orElseThrow().isProtectedRole()).isFalse();
    for (String r : new String[] {"FMB_SECRETARY", "NIYAZ_TREASURER", "NIYAZ_SECRETARY"}) {
      assertThat(roles.findByName(r).orElseThrow().isProtectedRole()).as(r).isTrue();
    }

    for (FinanceDepartment d : List.of(fmb, niyaz)) {
      List<ExpenseCategory> seeded = categories.findByDepartmentIdOrderByNameAsc(d.getId());
      assertThat(seeded).as(d.getCode()).hasSize(7).allMatch(ExpenseCategory::isActive);
      for (String code : new String[] {"OTHER", "CATERING", "CLEANING"}) {
        assertThat(seeded.stream().filter(c -> code.equals(c.getSystemCode()))).as(d.getCode() + " " + code).hasSize(1);
      }
    }
    assertThat(categories.findByDepartmentIdOrderByNameAsc(fmb.getId())).extracting(ExpenseCategory::getName)
        .contains("Thaali containers").doesNotContain("Containers");
    assertThat(categories.findByDepartmentIdOrderByNameAsc(niyaz.getId())).extracting(ExpenseCategory::getName)
        .contains("Containers").doesNotContain("Thaali containers");
  }

  @Test
  void secretarySeesTheFundButNoIncome() throws Exception {
    FinanceYear y = fmbYear();
    Person secretary = who("FMB_SECRETARY");

    JsonNode list = departmentsOf(secretary);
    assertThat(codes(list)).containsExactly("FMB");
    JsonNode fmb = list.get(0);
    assertThat(fmb.get("canSeeIncome").asBoolean()).isFalse();
    assertThat(fmb.get("hasIncome").asBoolean()).isTrue();
    assertThat(fmb.get("canChargeExpenses").asBoolean()).isTrue();
    assertThat(fmb.get("canReviewExpenses").asBoolean()).isFalse();
    assertThat(fmb.get("canSetupExpenses").asBoolean()).isTrue();
    assertThat(fmb.get("canPledge").asBoolean()).isFalse();
    assertThat(fmb.get("canCollect").asBoolean()).isFalse();

    assertThat(status(secretary, HttpMethod.GET, "/api/finance/FMB/years")).isEqualTo(200);
    String yp = "/api/finance/FMB/years/" + y.getId();
    assertThat(status(secretary, HttpMethod.GET, yp + "/families")).isEqualTo(403);
    assertThat(status(secretary, HttpMethod.GET, yp + "/summary")).isEqualTo(403);
    assertThat(status(secretary, HttpMethod.GET, yp + "/checks")).isEqualTo(403);
    assertThat(status(secretary, HttpMethod.GET, yp + "/reminders/preview")).isEqualTo(403);
  }

  @Test
  void niyazTreasurerSeesOnlyNiyaz() throws Exception {
    Person treasurer = who("NIYAZ_TREASURER");
    JsonNode list = departmentsOf(treasurer);
    assertThat(codes(list)).containsExactly("NIYAZ");
    JsonNode niyaz = list.get(0);
    assertThat(niyaz.get("hasIncome").asBoolean()).isFalse();
    assertThat(niyaz.get("canReviewExpenses").asBoolean()).isTrue();
    assertThat(niyaz.get("canSetupExpenses").asBoolean()).isTrue();
    assertThat(niyaz.get("canChargeExpenses").asBoolean()).isFalse();
    assertThat(status(treasurer, HttpMethod.GET, "/api/finance/FMB/years")).isEqualTo(403);
    assertThat(status(treasurer, HttpMethod.GET, "/api/finance/NIYAZ/years")).isEqualTo(200);
  }

  @Test
  void janabMayViewNiyazExpensesOnly() throws Exception {
    Person janab = who("FMB_TAKHMEEN");
    FinanceDepartment niyaz = departments.findByCode("NIYAZ").orElseThrow();
    assertThat(access.has(janab, niyaz, Capability.EXPENSE_READ)).isTrue();
    assertThat(access.has(janab, niyaz, Capability.EXPENSE_REVIEW)).isFalse();
    assertThat(access.has(janab, niyaz, Capability.EXPENSE_SETUP)).isFalse();
    assertThat(access.has(janab, niyaz, Capability.EXPENSE_CHARGE)).isFalse();
    assertThat(access.has(janab, niyaz, Capability.READ)).isFalse();
    assertThat(codes(departmentsOf(janab))).containsExactlyInAnyOrder("FMB", "NIYAZ");
  }

  /** The Niyaz fund has no income, so its treasurer reads and records none, even by a hand-made request. */
  @Test
  void aFundWithoutIncomeGivesNoIncomeAccess() throws Exception {
    Person treasurer = who("NIYAZ_TREASURER");
    FinanceDepartment niyaz = departments.findByCode("NIYAZ").orElseThrow();
    for (Capability c : new Capability[] {Capability.READ, Capability.PLEDGE, Capability.COLLECT}) {
      assertThat(access.has(treasurer, niyaz, c)).as(c.name()).isFalse();
    }
    for (Capability c : new Capability[] {Capability.EXPENSE_READ, Capability.EXPENSE_REVIEW, Capability.EXPENSE_SETUP}) {
      assertThat(access.has(treasurer, niyaz, c)).as(c.name()).isTrue();
    }
    JsonNode dto = departmentsOf(treasurer).get(0);
    assertThat(dto.get("canSeeIncome").asBoolean()).isFalse();
    assertThat(dto.get("canCollect").asBoolean()).isFalse();
    assertThat(dto.get("canPledge").asBoolean()).isFalse();

    FinanceYear y = new FinanceYear();
    y.setDepartment(niyaz);
    y.setLabel("T-NIYAZ-INCOME");
    y.setStartsOn(LocalDate.of(2027, 3, 10));
    y.setEndsOn(LocalDate.of(2028, 2, 27));
    y.setFirstUnitRate(BigDecimal.ZERO);
    y.setMultiUnitRate(BigDecimal.ZERO);
    y.setStatus(FinanceYear.Status.OPEN);
    y = years.saveAndFlush(y);
    Person family = data.person(true);
    String yp = "/api/finance/NIYAZ/years/" + y.getId();
    assertThat(status(treasurer, HttpMethod.GET, yp + "/families")).isEqualTo(403);
    assertThat(status(treasurer, HttpMethod.GET, yp + "/families/" + family.getId())).isEqualTo(403);
    String payment = "{\"personId\":" + family.getId() + ",\"paidOn\":\"" + LocalDate.now()
        + "\",\"method\":\"CHECK\",\"reference\":\"1042\",\"lines\":[{\"kind\":\"OTHER\",\"amount\":5}]}";
    MockHttpServletResponse paid = mvc.perform(request(HttpMethod.POST, yp + "/payments").cookie(data.session(treasurer))
        .contentType(org.springframework.http.MediaType.APPLICATION_JSON).content(payment)).andReturn().getResponse();
    assertThat(paid.getStatus()).isEqualTo(403);

    // The FMB treasurer keeps income access to FMB.
    Person fmbTreasurer = who("FMB_TREASURER");
    FinanceDepartment fmb = departments.findByCode("FMB").orElseThrow();
    assertThat(access.has(fmbTreasurer, fmb, Capability.COLLECT)).isTrue();
    assertThat(access.has(fmbTreasurer, fmb, Capability.READ)).isTrue();
    assertThat(departmentsOf(fmbTreasurer).get(0).get("canCollect").asBoolean()).isTrue();
  }

  @Test
  void adminIsRefusedEverywhereInFinanceAndExpenses() throws Exception {
    Person admin = who("ADMIN");
    assertThat(status(admin, HttpMethod.GET, "/api/finance/departments")).isEqualTo(403);
    assertThat(status(admin, HttpMethod.GET, "/api/expenses/mine")).isEqualTo(403);
  }
}
