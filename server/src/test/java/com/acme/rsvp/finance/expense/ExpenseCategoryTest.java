package com.acme.rsvp.finance.expense;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;

import java.time.Instant;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;

import com.acme.rsvp.finance.FinanceDepartmentRepository;
import com.acme.rsvp.model.Person;
import com.acme.rsvp.repository.PersonRepository;
import com.acme.rsvp.support.PostgresIntegrationTest;
import com.acme.rsvp.support.TestData;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/** Each fund's expense categories: who manages them, the name rule and the built-in ones. */
class ExpenseCategoryTest extends PostgresIntegrationTest {

  @Autowired MockMvc mvc;
  @Autowired TestData data;
  @Autowired PersonRepository persons;
  @Autowired FinanceDepartmentRepository departments;
  @Autowired ExpenseCategoryRepository categories;
  @Autowired JdbcTemplate jdbc;
  @Autowired ObjectMapper json;

  private Person who(String... roles) {
    Person p = data.person(true, roles);
    p.setPasswordChangedAt(Instant.now());
    return persons.saveAndFlush(p);
  }

  private MockHttpServletResponse call(Person actor, HttpMethod method, String path, String body) throws Exception {
    var req = request(method, "/api/finance" + path).cookie(data.session(actor));
    if (body != null) req.contentType(MediaType.APPLICATION_JSON).content(body);
    return mvc.perform(req).andReturn().getResponse();
  }

  private int status(Person actor, HttpMethod method, String path, String body) throws Exception {
    return call(actor, method, path, body).getStatus();
  }

  private static String name(String n) {
    return "{\"name\":\"" + n + "\"}";
  }

  private ExpenseCategory system(String dept, String code) {
    Long deptId = departments.findByCode(dept).orElseThrow().getId();
    return categories.findByDepartmentIdOrderByNameAsc(deptId).stream()
        .filter(c -> code.equals(c.getSystemCode())).findFirst().orElseThrow();
  }

  @Test
  void treasurerAndSecretaryManage_janabOnlyReads() throws Exception {
    Person treasurer = who("FMB_TREASURER");
    Person secretary = who("FMB_SECRETARY");
    Person janab = who("FMB_TAKHMEEN");
    assertThat(status(treasurer, HttpMethod.POST, "/FMB/expense-categories", name("Tarp hire"))).isEqualTo(200);
    assertThat(status(secretary, HttpMethod.POST, "/FMB/expense-categories", name("Gas refill"))).isEqualTo(200);
    assertThat(status(janab, HttpMethod.POST, "/FMB/expense-categories", name("Ice"))).isEqualTo(403);
    MockHttpServletResponse list = call(janab, HttpMethod.GET, "/FMB/expense-categories", null);
    assertThat(list.getStatus()).isEqualTo(200);
    JsonNode rows = json.readTree(list.getContentAsString());
    assertThat(rows.findValuesAsText("name")).contains("Tarp hire", "Gas refill", "Other");
  }

  @Test
  void namesAreUniquePerFundIgnoringCase() throws Exception {
    Person fmb = who("FMB_TREASURER");
    Person niyaz = who("NIYAZ_TREASURER");
    MockHttpServletResponse dup = call(fmb, HttpMethod.POST, "/FMB/expense-categories", name("groceries"));
    assertThat(dup.getStatus()).isEqualTo(400);
    assertThat(dup.getContentAsString()).contains("A category called groceries already exists.");
    assertThat(status(fmb, HttpMethod.POST, "/FMB/expense-categories", name("Propane"))).isEqualTo(200);
    assertThat(status(niyaz, HttpMethod.POST, "/NIYAZ/expense-categories", name("Propane"))).isEqualTo(200);
  }

  @Test
  void systemCategoriesAreFixed() throws Exception {
    Person fmb = who("FMB_TREASURER");
    for (String code : new String[] {"OTHER", "CATERING", "CLEANING"}) {
      ExpenseCategory c = system("FMB", code);
      assertThat(status(fmb, HttpMethod.PUT, "/FMB/expense-categories/" + c.getId(), name("Renamed " + code)))
          .isEqualTo(409);
      assertThat(status(fmb, HttpMethod.PUT, "/FMB/expense-categories/" + c.getId(),
          "{\"name\":\"" + c.getName() + "\",\"active\":false}")).isEqualTo(409);
      assertThat(status(fmb, HttpMethod.DELETE, "/FMB/expense-categories/" + c.getId(), null)).isEqualTo(409);
    }
  }

  @Test
  void aUsedCategoryIsRetiredNotDeleted() throws Exception {
    Person fmb = who("FMB_TREASURER");
    MockHttpServletResponse made = call(fmb, HttpMethod.POST, "/FMB/expense-categories", name("Napkins"));
    long id = json.readTree(made.getContentAsString()).get("id").asLong();
    long deptId = departments.findByCode("FMB").orElseThrow().getId();
    jdbc.update("INSERT INTO finance_expense_lines (department_id, source, category_id, amount, expense_date) "
        + "VALUES (?, 'CHARGE', ?, 12.50, CURRENT_DATE)", deptId, id);

    MockHttpServletResponse del = call(fmb, HttpMethod.DELETE, "/FMB/expense-categories/" + id, null);
    assertThat(del.getStatus()).isEqualTo(409);
    assertThat(del.getContentAsString()).contains("This category has been used. Retire it instead.");

    MockHttpServletResponse retired = call(fmb, HttpMethod.PUT, "/FMB/expense-categories/" + id,
        "{\"name\":\"Napkins\",\"active\":false}");
    assertThat(retired.getStatus()).isEqualTo(200);
    JsonNode dto = json.readTree(retired.getContentAsString());
    assertThat(dto.get("active").asBoolean()).isFalse();
    assertThat(dto.get("uses").asLong()).isEqualTo(1);
  }

  @Test
  void anUnusedCategoryCanBeDeleted_andAnotherFundsIdIsNotFound() throws Exception {
    Person fmb = who("FMB_TREASURER");
    Person niyaz = who("NIYAZ_TREASURER");
    long id = json.readTree(call(fmb, HttpMethod.POST, "/FMB/expense-categories", name("Skewers"))
        .getContentAsString()).get("id").asLong();
    assertThat(status(niyaz, HttpMethod.PUT, "/NIYAZ/expense-categories/" + id, name("Skewers"))).isEqualTo(404);
    assertThat(status(niyaz, HttpMethod.DELETE, "/NIYAZ/expense-categories/" + id, null)).isEqualTo(404);
    assertThat(status(fmb, HttpMethod.DELETE, "/FMB/expense-categories/" + id, null)).isEqualTo(204);
    assertThat(categories.findById(id)).isEmpty();
  }

  @Test
  void aFundsCategoriesAreClosedToTheOtherFund() throws Exception {
    Person niyaz = who("NIYAZ_TREASURER");
    assertThat(status(niyaz, HttpMethod.GET, "/FMB/expense-categories", null)).isEqualTo(403);
    assertThat(status(niyaz, HttpMethod.GET, "/NIYAZ/expense-categories", null)).isEqualTo(200);
  }
}
