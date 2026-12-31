package com.acme.rsvp.finance.expense;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Collectors;

import javax.sql.DataSource;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.transaction.AfterTransaction;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMultipartHttpServletRequestBuilder;

import com.acme.rsvp.finance.FinanceDepartmentRepository;
import com.acme.rsvp.finance.FinanceYear;
import com.acme.rsvp.finance.FinanceYearRepository;
import com.acme.rsvp.model.EventStatus;
import com.acme.rsvp.model.Person;
import com.acme.rsvp.model.ThaaliEvent;
import com.acme.rsvp.repository.EventRepository;
import com.acme.rsvp.repository.PersonRepository;
import com.acme.rsvp.support.PostgresIntegrationTest;
import com.acme.rsvp.support.TestData;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;

/** Each fund's treasurer reviews that fund's part of a receipt: re-split, approve, send back, reopen. */
class ExpenseReviewTest extends PostgresIntegrationTest {

  private static final byte[] JPEG = jpeg();
  private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.US);

  @Autowired MockMvc mvc;
  @Autowired TestData data;
  @Autowired PersonRepository persons;
  @Autowired EventRepository events;
  @Autowired FinanceDepartmentRepository departments;
  @Autowired FinanceYearRepository years;
  @Autowired ExpenseCategoryRepository categories;
  @Autowired JdbcTemplate jdbc;
  @Autowired ObjectMapper json;
  @Autowired DataSource dataSource;
  @PersistenceContext EntityManager entityManager;

  private static byte[] jpeg() {
    byte[] b = new byte[64];
    b[0] = (byte) 0xFF;
    b[1] = (byte) 0xD8;
    b[2] = (byte) 0xFF;
    b[3] = (byte) 0xE0;
    return b;
  }

  /* ---------------------------------------------------------------- set-up */

  private Person who(String... roles) {
    Person p = data.person(true, roles);
    p.setPasswordChangedAt(Instant.now());
    return persons.saveAndFlush(p);
  }

  private ThaaliEvent thaali(LocalDate on) {
    ThaaliEvent e = new ThaaliEvent();
    e.setTitle("Test event");
    e.setEventDate(on);
    e.setStatus(EventStatus.PUBLISHED);
    e.setRegistrationOpenAt(OffsetDateTime.now().minusDays(60));
    e.setRegistrationCloseAt(OffsetDateTime.now().minusDays(59));
    return events.saveAndFlush(e);
  }

  private FinanceYear year(String fund, LocalDate start, LocalDate end, FinanceYear.Status status) {
    FinanceYear y = new FinanceYear();
    y.setDepartment(departments.findByCode(fund).orElseThrow());
    y.setLabel("T-" + fund + "-" + start);
    y.setStartsOn(start);
    y.setEndsOn(end);
    y.setFirstUnitRate(BigDecimal.ZERO);
    y.setMultiUnitRate(BigDecimal.ZERO);
    y.setStatus(status);
    return years.saveAndFlush(y);
  }

  /** An open year around today for the fund. */
  private FinanceYear openYear(String fund) {
    return year(fund, LocalDate.now().minusDays(100), LocalDate.now().plusDays(250), FinanceYear.Status.OPEN);
  }

  private long category(String fund, String name) {
    long deptId = departments.findByCode(fund).orElseThrow().getId();
    return categories.findByDepartmentIdOrderByNameAsc(deptId).stream()
        .filter(c -> name.equals(c.getName())).findFirst().orElseThrow().getId();
  }

  private String fmb(Long eventId, String amount) {
    return part(eventId == null ? "FMB" : null, eventId, category("FMB", "Groceries"), amount);
  }

  private String niyaz(String amount) {
    return part("NIYAZ", null, category("NIYAZ", "Kitchen supplies"), amount);
  }

  private static String part(String fundCode, Long eventId, long categoryId, String amount) {
    return "{\"fundCode\":" + (fundCode == null ? "null" : "\"" + fundCode + "\"")
        + ",\"eventId\":" + eventId + ",\"categoryId\":" + categoryId + ",\"amount\":" + amount + "}";
  }

  private static String receipt(String total, String... parts) {
    return receipt(false, total, parts);
  }

  private static String receipt(boolean noRepayment, String total, String... parts) {
    return "{\"storeName\":\"Corner Grocer\",\"purchasedOn\":\"" + LocalDate.now() + "\",\"total\":" + total
        + ",\"noRepayment\":" + noRepayment + ",\"parts\":[" + String.join(",", parts) + "]}";
  }

  private static String parts(String... parts) {
    return "{\"parts\":[" + String.join(",", parts) + "]}";
  }

  /* ---------------------------------------------------------------- calls */

  private MockHttpServletResponse shopperSends(HttpMethod method, String path, Person actor, String body,
      byte[]... uploads) throws Exception {
    MockMultipartHttpServletRequestBuilder req = multipart(method, "/api/expenses" + path);
    req.file(new MockMultipartFile("data", "", "application/json", body.getBytes(StandardCharsets.UTF_8)));
    for (byte[] u : uploads) req.file(new MockMultipartFile("files", "receipt", "application/octet-stream", u));
    req.cookie(data.session(actor));
    return mvc.perform(req).andReturn().getResponse();
  }

  private long submit(Person shopper, String body) throws Exception {
    return ok(shopperSends(HttpMethod.POST, "/receipts", shopper, body, JPEG)).get("id").asLong();
  }

  private MockHttpServletResponse call(Person actor, HttpMethod method, String path, String body) throws Exception {
    var req = request(method, path).cookie(data.session(actor));
    if (body != null) req.contentType(MediaType.APPLICATION_JSON).content(body);
    return mvc.perform(req).andReturn().getResponse();
  }

  private MockHttpServletResponse finance(Person actor, HttpMethod method, String path, String body)
      throws Exception {
    return call(actor, method, "/api/finance" + path, body);
  }

  /** Approves what the screen would show: the fund's waiting lines as they are now. */
  private MockHttpServletResponse approve(Person actor, String fund, long id, boolean useOpenYear) throws Exception {
    return approve(actor, fund, id, useOpenYear, shown(id, fund));
  }

  private MockHttpServletResponse approve(Person actor, String fund, long id, boolean useOpenYear, List<Long> lineIds)
      throws Exception {
    return finance(actor, HttpMethod.POST, "/" + fund + "/expenses/receipts/" + id + "/approve",
        "{\"useOpenYear\":" + useOpenYear + ",\"lineIds\":" + json(lineIds) + "}");
  }

  private MockHttpServletResponse sendBack(Person actor, String fund, long id, String reason, boolean wrongShare)
      throws Exception {
    return sendBack(actor, fund, id, reason, wrongShare, shown(id, fund));
  }

  private MockHttpServletResponse sendBack(Person actor, String fund, long id, String reason, boolean wrongShare,
      List<Long> lineIds) throws Exception {
    return finance(actor, HttpMethod.POST, "/" + fund + "/expenses/receipts/" + id + "/send-back",
        "{\"reason\":\"" + reason + "\",\"wrongShare\":" + wrongShare + ",\"lineIds\":" + json(lineIds) + "}");
  }

  /** The fund's waiting line ids, as the review screen shows them; a made-up id when there are none. */
  private List<Long> shown(long receiptId, String fund) {
    List<Long> ids = waitingIds(receiptId, fund);
    return ids.isEmpty() ? List.of(0L) : ids;
  }

  private static String json(List<Long> ids) {
    return "[" + ids.stream().map(String::valueOf).collect(Collectors.joining(",")) + "]";
  }

  private JsonNode ok(MockHttpServletResponse r) throws Exception {
    assertThat(r.getStatus()).as(r.getContentAsString()).isEqualTo(200);
    return json.readTree(r.getContentAsString());
  }

  /* ---------------------------------------------------------------- reading the database */

  private String status(long receiptId, String fund) {
    return jdbc.queryForObject("SELECT l.status FROM finance_expense_lines l JOIN finance_departments d "
        + "ON d.id = l.department_id WHERE l.receipt_id = ? AND d.code = ?", String.class, receiptId, fund);
  }

  private Long yearId(long receiptId, String fund) {
    return jdbc.queryForObject("SELECT l.year_id FROM finance_expense_lines l JOIN finance_departments d "
        + "ON d.id = l.department_id WHERE l.receipt_id = ? AND d.code = ?", Long.class, receiptId, fund);
  }

  private List<Long> waitingIds(long receiptId, String fund) {
    return jdbc.queryForList("SELECT l.id FROM finance_expense_lines l JOIN finance_departments d "
        + "ON d.id = l.department_id WHERE l.receipt_id = ? AND d.code = ? AND l.status = 'WAITING' ORDER BY l.id",
        Long.class, receiptId, fund);
  }

  private List<String> statuses(long receiptId) {
    return jdbc.queryForList("SELECT status FROM finance_expense_lines WHERE receipt_id = ? ORDER BY id",
        String.class, receiptId);
  }

  private int auditRows(long receiptId, String action) {
    return jdbc.queryForObject("SELECT count(*) FROM finance_audit_log WHERE entity = 'EXPENSE' "
        + "AND entity_id = ? AND action = ?", Integer.class, receiptId, action);
  }

  private int auditRows(long receiptId, String action, String fund) {
    return jdbc.queryForObject("SELECT count(*) FROM finance_audit_log a JOIN finance_departments d "
        + "ON d.id = a.department_id WHERE a.entity = 'EXPENSE' AND a.entity_id = ? AND a.action = ? "
        + "AND d.code = ?", Integer.class, receiptId, action, fund);
  }

  private void sql(String update, Object... args) {
    jdbc.update(update, args);
    entityManager.clear();
  }

  /* ---------------------------------------------------------------- tests */

  @Test
  void theQueueShowsOnlyThisFundsWaitingReceipts_oldestFirst() throws Exception {
    Person shopper = who("SHOPPER");
    long first = submit(shopper, receipt("20.00", fmb(null, "20.00")));
    long niyazOnly = submit(shopper, receipt("15.00", niyaz("15.00")));
    long mixed = submit(shopper, receipt("50.00", fmb(null, "30.00"), niyaz("20.00")));
    long approved = submit(shopper, receipt("10.00", fmb(null, "10.00")));
    sql("UPDATE finance_expense_lines SET status = 'APPROVED' WHERE receipt_id = ?", approved);

    JsonNode queue = ok(finance(who("FMB_TREASURER"), HttpMethod.GET, "/FMB/expenses/review", null));
    List<Long> ids = new ArrayList<>();
    queue.forEach(r -> ids.add(r.get("receipt").get("id").asLong()));
    assertThat(ids).containsExactly(first, mixed).doesNotContain(niyazOnly, approved);

    JsonNode mixedRow = queue.get(1);
    assertThat(mixedRow.get("fundShare").decimalValue()).isEqualByComparingTo("30.00");
    assertThat(mixedRow.get("hasOtherFunds").asBoolean()).isTrue();
    assertThat(mixedRow.get("receipt").get("lines")).hasSize(2);
    assertThat(queue.get(0).get("hasOtherFunds").asBoolean()).isFalse();
  }

  @Test
  void approvingSetsTheYearAndLeavesTheOtherFundWaiting() throws Exception {
    Person shopper = who("SHOPPER");
    Person treasurer = who("FMB_TREASURER");
    FinanceYear y = openYear("FMB");
    ThaaliEvent t = thaali(LocalDate.now().minusDays(2));
    long id = submit(shopper, receipt("142.30", fmb(t.getId(), "96.10"), niyaz("46.20")));

    JsonNode dto = ok(approve(treasurer, "FMB", id, false));
    assertThat(dto.get("fundShare").decimalValue()).isEqualByComparingTo("96.10");
    assertThat(status(id, "FMB")).isEqualTo("APPROVED");
    assertThat(yearId(id, "FMB")).isEqualTo(y.getId());
    assertThat(status(id, "NIYAZ")).isEqualTo("WAITING");
    assertThat(yearId(id, "NIYAZ")).isNull();
    assertThat(jdbc.queryForObject("SELECT reviewed_by FROM finance_expense_lines l JOIN finance_departments d "
        + "ON d.id = l.department_id WHERE l.receipt_id = ? AND d.code = 'FMB'", Long.class, id))
        .isEqualTo(treasurer.getId());
    assertThat(auditRows(id, "APPROVE")).isEqualTo(1);

    JsonNode one = ok(finance(treasurer, HttpMethod.GET, "/FMB/expenses/receipts/" + id, null));
    assertThat(one.get("receipt").get("locked").asBoolean()).isTrue();
    assertThat(ok(finance(treasurer, HttpMethod.GET, "/FMB/expenses/review", null))).isEmpty();
  }

  @Test
  void approvingTwiceChangesNothing() throws Exception {
    Person treasurer = who("FMB_TREASURER");
    openYear("FMB");
    long id = submit(who("SHOPPER"), receipt("20.00", fmb(null, "20.00")));
    List<Long> seen = waitingIds(id, "FMB");
    ok(approve(treasurer, "FMB", id, false, seen));
    // A second press sends lines that no longer wait: the receipt changed, and nothing else does.
    MockHttpServletResponse again = approve(treasurer, "FMB", id, false, seen);
    assertThat(again.getStatus()).isEqualTo(409);
    assertThat(again.getContentAsString()).contains("This receipt changed. Review it again.");
    assertThat(statuses(id)).containsExactly("APPROVED");
    assertThat(auditRows(id, "APPROVE")).isEqualTo(1);
  }

  @Test
  void aContributionBecomesSettledNotApproved() throws Exception {
    Person shopper = who("SHOPPER");
    openYear("FMB");
    long id = submit(shopper, receipt(true, "25.00", fmb(null, "25.00")));
    ok(approve(who("FMB_TREASURER"), "FMB", id, false));
    assertThat(statuses(id)).containsExactly("SETTLED");

    JsonNode mine = ok(call(shopper, HttpMethod.GET, "/api/expenses/mine", null));
    assertThat(mine.get("approved").decimalValue()).isEqualByComparingTo("0");
  }

  @Test
  void noOpenYearForTheDateIsRefusedWithAWayOut() throws Exception {
    Person treasurer = who("FMB_TREASURER");
    LocalDate later = LocalDate.now().plusDays(30);
    FinanceYear y = year("FMB", later, later.plusDays(300), FinanceYear.Status.OPEN);
    ThaaliEvent t = thaali(LocalDate.now().minusDays(2));
    long id = submit(who("SHOPPER"), receipt("40.00", fmb(t.getId(), "40.00")));

    MockHttpServletResponse refused = approve(treasurer, "FMB", id, false);
    assertThat(refused.getStatus()).isEqualTo(409);
    String fundName = departments.findByCode("FMB").orElseThrow().getName();
    assertThat(refused.getContentAsString()).contains("No open " + fundName + " year covers "
        + DAY.format(t.getEventDate()) + ". You can count it in the current open year instead.");
    assertThat(statuses(id)).containsExactly("WAITING");

    ok(approve(treasurer, "FMB", id, true));
    assertThat(status(id, "FMB")).isEqualTo("APPROVED");
    assertThat(yearId(id, "FMB")).isEqualTo(y.getId());
  }

  @Test
  void aFundWithNoOpenYearCannotApprove() throws Exception {
    long id = submit(who("SHOPPER"), receipt("15.00", niyaz("15.00")));
    MockHttpServletResponse refused = approve(who("NIYAZ_TREASURER"), "NIYAZ", id, false);
    assertThat(refused.getStatus()).isEqualTo(409);
    assertThat(refused.getContentAsString()).contains("This fund has no open year. Ask the Super Admin to open one.");
    assertThat(approve(who("NIYAZ_TREASURER"), "NIYAZ", id, true).getStatus()).isEqualTo(409);
  }

  @Test
  void theTreasurerMayResplitTheirOwnShareOnly() throws Exception {
    Person treasurer = who("FMB_TREASURER");
    long id = submit(who("SHOPPER"), receipt("142.30", fmb(null, "96.10"), niyaz("46.20")));
    String path = "/FMB/expenses/receipts/" + id + "/lines";

    JsonNode dto = ok(finance(treasurer, HttpMethod.PUT, path, parts(fmb(null, "60.00"), fmb(null, "36.10"))));
    assertThat(dto.get("fundShare").decimalValue()).isEqualByComparingTo("96.10");
    List<BigDecimal> fmbAmounts = new ArrayList<>();
    dto.get("receipt").get("lines").forEach(l -> {
      if ("FMB".equals(l.get("fundCode").asText())) fmbAmounts.add(l.get("amount").decimalValue().setScale(2));
    });
    assertThat(fmbAmounts).containsExactlyInAnyOrder(new BigDecimal("60.00"), new BigDecimal("36.10"));
    assertThat(statuses(id)).containsOnly("WAITING").hasSize(3);
    assertThat(auditRows(id, "RESPLIT")).isEqualTo(1);

    MockHttpServletResponse short_ = finance(treasurer, HttpMethod.PUT, path,
        parts(fmb(null, "60.00"), fmb(null, "30.00")));
    assertThat(short_.getStatus()).isEqualTo(400);
    assertThat(short_.getContentAsString()).contains("The parts add up to $90.00, not $96.10.");
    assertThat(finance(treasurer, HttpMethod.PUT, path, parts(fmb(null, "60.00"), niyaz("36.10"))).getStatus())
        .isEqualTo(400);
    assertThat(finance(who("NIYAZ_TREASURER"), HttpMethod.PUT, path, parts(fmb(null, "96.10"))).getStatus())
        .isEqualTo(403);
    assertThat(statuses(id)).hasSize(3);
  }

  /** Approves the fund's waiting lines, the first for `approved` only, the rest in full. */
  private MockHttpServletResponse approvePart(Person actor, String fund, long id, String approved, String reason)
      throws Exception {
    List<Long> ids = shown(id, fund);
    return finance(actor, HttpMethod.POST, "/" + fund + "/expenses/receipts/" + id + "/approve",
        "{\"useOpenYear\":false,\"lineIds\":" + json(ids) + ",\"adjustments\":[{\"lineId\":" + ids.get(0)
            + ",\"approvedAmount\":" + approved + "}]"
            + (reason == null ? "" : ",\"declineReason\":\"" + reason + "\"") + "}");
  }

  private List<String> fmbLines(long receiptId) {
    return jdbc.queryForList("SELECT l.status || ' ' || l.amount || ' ' || coalesce(l.year_id::text, '-') || ' ' "
        + "|| coalesce(l.declined_reason, '-') FROM finance_expense_lines l JOIN finance_departments d "
        + "ON d.id = l.department_id WHERE l.receipt_id = ? AND d.code = 'FMB' ORDER BY l.status, l.amount",
        String.class, receiptId);
  }

  @Test
  void aTreasurerMayApproveLessThanWasClaimed() throws Exception {
    FinanceYear y = openYear("FMB");
    Person treasurer = who("FMB_TREASURER");
    Person shopper = who("SHOPPER");
    long id = submit(shopper, receipt("500.00", fmb(null, "500.00")));

    MockHttpServletResponse noReason = approvePart(treasurer, "FMB", id, "450.00", null);
    assertThat(noReason.getStatus()).isEqualTo(400);
    assertThat(noReason.getContentAsString()).contains("Say why part of it is not approved.");
    MockHttpServletResponse tooMuch = approvePart(treasurer, "FMB", id, "500.01", "x");
    assertThat(tooMuch.getStatus()).isEqualTo(400);
    assertThat(tooMuch.getContentAsString()).contains("You cannot approve more than was claimed.");
    assertThat(approvePart(treasurer, "FMB", id, "-1", "x").getStatus()).isEqualTo(400);
    assertThat(statuses(id)).containsExactly("WAITING");

    JsonNode dto = ok(approvePart(treasurer, "FMB", id, "450.00", "Personal items on the bill"));
    assertThat(fmbLines(id)).containsExactly("APPROVED 450.00 " + y.getId() + " -",
        "DECLINED 50.00 - Personal items on the bill");
    assertThat(dto.get("receipt").get("locked").asBoolean()).isTrue();
    assertThat(dto.get("receipt").get("total").decimalValue()).isEqualByComparingTo("500.00");

    // The shopper is owed only what was approved, sees why, and can no longer change or withdraw it.
    JsonNode mine = ok(call(shopper, HttpMethod.GET, "/api/expenses/mine", null));
    assertThat(mine.get("approved").decimalValue()).isEqualByComparingTo("450.00");
    assertThat(mine.get("waiting").decimalValue()).isEqualByComparingTo("0");
    List<String> reasons = new ArrayList<>();
    mine.get("open").get(0).get("lines").forEach(l -> {
      if ("DECLINED".equals(l.get("status").asText())) reasons.add(l.get("declinedReason").asText());
    });
    assertThat(reasons).containsExactly("Personal items on the bill");
    assertThat(call(shopper, HttpMethod.DELETE, "/api/expenses/receipts/" + id, null).getStatus()).isEqualTo(409);

    // Only the approved part is owed by the fund.
    JsonNode toPay = ok(finance(treasurer, HttpMethod.GET, "/FMB/expenses/to-pay", null));
    assertThat(toPay.get(0).get("total").decimalValue()).isEqualByComparingTo("450.00");

    // Undoing the approval brings both parts back to be reviewed.
    ok(finance(treasurer, HttpMethod.POST, "/FMB/expenses/receipts/" + id + "/reopen", "{}"));
    assertThat(fmbLines(id)).containsExactly("WAITING 50.00 - -", "WAITING 450.00 - -");
  }

  @Test
  void approvingNothingOfAPartNeedsNoYear_andLeavesTheOtherFundAlone() throws Exception {
    Person treasurer = who("FMB_TREASURER");
    long id = submit(who("SHOPPER"), receipt("70.00", fmb(null, "40.00"), niyaz("30.00")));

    ok(approvePart(treasurer, "FMB", id, "0", "Not an FMB expense"));
    assertThat(fmbLines(id)).containsExactly("DECLINED 40.00 - Not an FMB expense");
    assertThat(status(id, "NIYAZ")).isEqualTo("WAITING");
    assertThat(ok(finance(treasurer, HttpMethod.GET, "/FMB/expenses/to-pay", null))).isEmpty();
  }

  private static List<String> claimed(JsonNode claim) {
    List<String> out = new ArrayList<>();
    claim.forEach(c -> out.add(c.get("fundCode").asText() + " " + c.get("categoryName").asText() + " "
        + c.get("amount").decimalValue().setScale(2)));
    return out;
  }

  @Test
  void theShoppersClaimIsKeptWhenATreasurerChangesTheSplit() throws Exception {
    Person treasurer = who("FMB_TREASURER");
    Person shopper = who("SHOPPER");
    String body = receipt("142.30", fmb(null, "96.10"), niyaz("46.20"));
    long id = submit(shopper, body);
    String path = "/FMB/expenses/receipts/" + id + "/lines";

    // Saving the same split changes nothing, so there is nothing to keep.
    JsonNode same = ok(finance(treasurer, HttpMethod.PUT, path, parts(fmb(null, "96.10"))));
    assertThat(same.get("receipt").get("shopperClaim").isNull()).isTrue();

    JsonNode changed = ok(finance(treasurer, HttpMethod.PUT, path, parts(fmb(null, "60.00"), fmb(null, "36.10"))));
    JsonNode claim = changed.get("receipt").get("shopperClaim");
    assertThat(claimed(claim)).containsExactlyInAnyOrder("FMB Groceries 96.10", "NIYAZ Kitchen supplies 46.20");

    // A second change still shows what the shopper claimed, not the first change.
    JsonNode again = ok(finance(treasurer, HttpMethod.PUT, path, parts(fmb(null, "50.00"), fmb(null, "46.10"))));
    assertThat(claimed(again.get("receipt").get("shopperClaim")))
        .containsExactlyInAnyOrder("FMB Groceries 96.10", "NIYAZ Kitchen supplies 46.20");
    JsonNode mine = ok(call(shopper, HttpMethod.GET, "/api/expenses/mine", null));
    assertThat(mine.get("open").get(0).get("shopperClaim")).hasSize(2);

    // When the shopper restates the receipt, that is the claim.
    JsonNode restated = ok(shopperSends(HttpMethod.PUT, "/receipts/" + id, shopper, body));
    assertThat(restated.get("shopperClaim").isNull()).isTrue();
  }

  @Test
  void sendBackNeedsAReason_andTheShopperFixesAndResubmits() throws Exception {
    Person shopper = who("SHOPPER");
    Person treasurer = who("FMB_TREASURER");
    String body = receipt("20.00", fmb(null, "20.00"));
    long id = submit(shopper, body);

    assertThat(sendBack(treasurer, "FMB", id, " ", false).getStatus()).isEqualTo(400);
    assertThat(statuses(id)).containsExactly("WAITING");

    JsonNode dto = ok(sendBack(treasurer, "FMB", id, "Wrong store on the receipt", false));
    JsonNode line = dto.get("receipt").get("lines").get(0);
    assertThat(line.get("status").asText()).isEqualTo("SENT_BACK");
    assertThat(line.get("sentBackReason").asText()).isEqualTo("Wrong store on the receipt");
    assertThat(auditRows(id, "SEND_BACK")).isEqualTo(1);

    ok(shopperSends(HttpMethod.PUT, "/receipts/" + id, shopper, body));
    assertThat(statuses(id)).containsExactly("WAITING");
  }

  @Test
  void aWrongShareSendsBackEveryUnpaidPart() throws Exception {
    Person shopper = who("SHOPPER");
    openYear("NIYAZ");
    long id = submit(shopper, receipt("142.30", fmb(null, "96.10"), niyaz("46.20")));
    ok(approve(who("NIYAZ_TREASURER"), "NIYAZ", id, false));
    assertThat(yearId(id, "NIYAZ")).isNotNull();

    ok(sendBack(who("FMB_TREASURER"), "FMB", id, "The split looks wrong", true));
    assertThat(status(id, "FMB")).isEqualTo("SENT_BACK");
    assertThat(status(id, "NIYAZ")).isEqualTo("SENT_BACK");
    assertThat(yearId(id, "NIYAZ")).isNull();

    ok(shopperSends(HttpMethod.PUT, "/receipts/" + id, shopper,
        receipt("142.30", fmb(null, "100.00"), niyaz("42.30"))));
    assertThat(statuses(id)).containsExactly("WAITING", "WAITING");
  }

  @Test
  void aWrongShareLeavesARecordInTheOtherFund() throws Exception {
    openYear("NIYAZ");
    long id = submit(who("SHOPPER"), receipt("142.30", fmb(null, "96.10"), niyaz("46.20")));
    ok(approve(who("NIYAZ_TREASURER"), "NIYAZ", id, false));

    ok(sendBack(who("FMB_TREASURER"), "FMB", id, "The split looks wrong", true));
    assertThat(auditRows(id, "SEND_BACK", "FMB")).isEqualTo(1);
    assertThat(auditRows(id, "SEND_BACK", "NIYAZ")).isEqualTo(1);

    // A plain send-back touches only the acting fund, so only it gets a row.
    long plain = submit(who("SHOPPER"), receipt("50.00", fmb(null, "30.00"), niyaz("20.00")));
    ok(sendBack(who("FMB_TREASURER"), "FMB", plain, "Blurry photo", false));
    assertThat(auditRows(plain, "SEND_BACK", "FMB")).isEqualTo(1);
    assertThat(auditRows(plain, "SEND_BACK", "NIYAZ")).isZero();
  }

  @Test
  void aFundPaidReceiptIsNeverSentBack() throws Exception {
    long id = submit(who("SHOPPER"), receipt("142.30", fmb(null, "96.10"), niyaz("46.20")));
    sql("UPDATE finance_receipts SET fund_paid = TRUE WHERE id = ?", id);
    sql("UPDATE finance_expense_lines SET status = 'SETTLED' WHERE receipt_id = ? AND amount = 46.20", id);

    MockHttpServletResponse refused = sendBack(who("FMB_TREASURER"), "FMB", id, "The split looks wrong", true);
    assertThat(refused.getStatus()).isEqualTo(409);
    assertThat(refused.getContentAsString()).contains("This receipt was paid from the fund, so it cannot be sent back.");
    assertThat(sendBack(who("FMB_TREASURER"), "FMB", id, "Blurry photo", false).getStatus()).isEqualTo(409);
    assertThat(status(id, "FMB")).isEqualTo("WAITING");
    assertThat(status(id, "NIYAZ")).isEqualTo("SETTLED");
  }

  @Test
  void aPaidPartStaysFixedWhenTheRestIsSentBack() throws Exception {
    Person shopper = who("SHOPPER");
    long id = submit(shopper, receipt("142.30", fmb(null, "96.10"), niyaz("46.20")));
    sql("UPDATE finance_expense_lines SET status = 'PAID' WHERE receipt_id = ? AND amount = 46.20", id);

    ok(sendBack(who("FMB_TREASURER"), "FMB", id, "The split looks wrong", true));
    assertThat(status(id, "FMB")).isEqualTo("SENT_BACK");
    assertThat(status(id, "NIYAZ")).isEqualTo("PAID");

    assertThat(shopperSends(HttpMethod.PUT, "/receipts/" + id, shopper,
        receipt("150.00", fmb(null, "103.80"))).getStatus()).isEqualTo(400);
    assertThat(shopperSends(HttpMethod.PUT, "/receipts/" + id, shopper,
        receipt("142.30", fmb(null, "90.00"), fmb(null, "10.00"))).getStatus()).isEqualTo(400);
    ok(shopperSends(HttpMethod.PUT, "/receipts/" + id, shopper,
        receipt("142.30", fmb(null, "50.00"), fmb(null, "46.10"))));
    assertThat(statuses(id)).containsExactlyInAnyOrder("PAID", "WAITING", "WAITING");
  }

  @Test
  void reopenUndoesAnUnpaidApproval() throws Exception {
    Person treasurer = who("FMB_TREASURER");
    openYear("FMB");
    long id = submit(who("SHOPPER"), receipt("20.00", fmb(null, "20.00")));
    ok(approve(treasurer, "FMB", id, false));

    JsonNode dto = ok(finance(treasurer, HttpMethod.POST, "/FMB/expenses/receipts/" + id + "/reopen", null));
    assertThat(dto.get("receipt").get("lines").get(0).get("status").asText()).isEqualTo("WAITING");
    assertThat(statuses(id)).containsExactly("WAITING");
    assertThat(yearId(id, "FMB")).isNull();
    assertThat(auditRows(id, "REOPEN")).isEqualTo(1);

    sql("UPDATE finance_receipts SET fund_paid = TRUE WHERE id = ?", id);
    ok(approve(treasurer, "FMB", id, false));
    assertThat(finance(treasurer, HttpMethod.POST, "/FMB/expenses/receipts/" + id + "/reopen", null).getStatus())
        .isEqualTo(409);
  }

  @Test
  void onlyTheFundsTreasurerReviews() throws Exception {
    openYear("FMB");
    long id = submit(who("SHOPPER"), receipt("20.00", fmb(null, "20.00")));
    for (String role : new String[] {"FMB_SECRETARY", "FMB_TAKHMEEN"}) {
      Person p = who(role);
      assertThat(finance(p, HttpMethod.GET, "/FMB/expenses/review", null).getStatus()).as(role).isEqualTo(200);
      assertThat(finance(p, HttpMethod.GET, "/FMB/expenses/receipts/" + id, null).getStatus()).as(role)
          .isEqualTo(200);
      assertThat(approve(p, "FMB", id, false).getStatus()).as(role).isEqualTo(403);
      assertThat(sendBack(p, "FMB", id, "No", false).getStatus()).as(role).isEqualTo(403);
    }
    Person niyazTreasurer = who("NIYAZ_TREASURER");
    assertThat(finance(niyazTreasurer, HttpMethod.GET, "/FMB/expenses/review", null).getStatus()).isEqualTo(403);
    assertThat(approve(niyazTreasurer, "FMB", id, false).getStatus()).isEqualTo(403);
    // The receipt has no Niyaz line, so in the Niyaz fund it does not exist.
    assertThat(finance(niyazTreasurer, HttpMethod.GET, "/NIYAZ/expenses/receipts/" + id, null).getStatus())
        .isEqualTo(404);
    assertThat(approve(niyazTreasurer, "NIYAZ", id, false).getStatus()).isEqualTo(404);
    assertThat(statuses(id)).containsExactly("WAITING");
  }

  @Test
  void aTreasurerMayApproveTheirOwnReceipt() throws Exception {
    openYear("FMB");
    Person treasurer = who("FMB_TREASURER", "SHOPPER");
    long id = submit(treasurer, receipt("20.00", fmb(null, "20.00")));
    ok(approve(treasurer, "FMB", id, false));
    assertThat(statuses(id)).containsExactly("APPROVED");
  }

  /* ---------------------------------------------------------------- what the treasurer saw */

  @Test
  void approvingOrSendingBackWhatTheTreasurerDidNotSeeIsRefused() throws Exception {
    Person shopper = who("SHOPPER");
    Person treasurer = who("FMB_TREASURER");
    openYear("FMB");
    long id = submit(shopper, receipt("20.00", fmb(null, "20.00")));
    List<Long> seen = waitingIds(id, "FMB");

    // The shopper changes the receipt while the review screen is open.
    ok(shopperSends(HttpMethod.PUT, "/receipts/" + id, shopper, receipt("25.00", fmb(null, "25.00"))));

    MockHttpServletResponse refused = approve(treasurer, "FMB", id, false, seen);
    assertThat(refused.getStatus()).isEqualTo(409);
    assertThat(refused.getContentAsString()).contains("This receipt changed. Review it again.");
    MockHttpServletResponse notSent = sendBack(treasurer, "FMB", id, "Blurry photo", false, seen);
    assertThat(notSent.getStatus()).isEqualTo(409);
    assertThat(notSent.getContentAsString()).contains("This receipt changed. Review it again.");
    assertThat(statuses(id)).containsExactly("WAITING");
    assertThat(auditRows(id, "APPROVE")).isZero();
    assertThat(auditRows(id, "SEND_BACK")).isZero();

    // Showing only some of the waiting parts is a difference too.
    long two = submit(shopper, receipt("30.00", fmb(null, "10.00"), fmb(null, "20.00")));
    assertThat(approve(treasurer, "FMB", two, false, waitingIds(two, "FMB").subList(0, 1)).getStatus())
        .isEqualTo(409);
    assertThat(statuses(two)).containsOnly("WAITING");

    assertThat(approve(treasurer, "FMB", id, false, List.of()).getStatus()).isEqualTo(400);
    JsonNode dto = ok(approve(treasurer, "FMB", id, false, waitingIds(id, "FMB")));
    assertThat(dto.get("receipt").get("total").decimalValue()).isEqualByComparingTo("25.00");
    assertThat(statuses(id)).containsExactly("APPROVED");
  }

  /* ---------------------------------------------------------------- closed years */

  @Test
  void anApprovalInAClosedYearCannotBeUndone() throws Exception {
    FinanceYear y = openYear("FMB");
    Person fmbTreasurer = who("FMB_TREASURER");
    long id = submit(who("SHOPPER"), receipt("50.00", fmb(null, "30.00"), niyaz("20.00")));
    ok(approve(fmbTreasurer, "FMB", id, false));
    sql("UPDATE finance_years SET status = 'CLOSED' WHERE id = ?", y.getId());

    MockHttpServletResponse reopen = finance(fmbTreasurer, HttpMethod.POST, "/FMB/expenses/receipts/" + id + "/reopen", null);
    assertThat(reopen.getStatus()).isEqualTo(409);
    assertThat(reopen.getContentAsString()).contains("This expense counts in a closed year, so its approval cannot be undone.");
    assertThat(status(id, "FMB")).isEqualTo("APPROVED");
    assertThat(yearId(id, "FMB")).isEqualTo(y.getId());

    // The Niyaz treasurer's "the split is wrong" would pull the FMB part out of its closed year.
    Person niyazTreasurer = who("NIYAZ_TREASURER");
    MockHttpServletResponse wrongShare = sendBack(niyazTreasurer, "NIYAZ", id, "The split looks wrong", true);
    assertThat(wrongShare.getStatus()).isEqualTo(409);
    assertThat(wrongShare.getContentAsString()).contains("This expense counts in a closed year, so it cannot be sent back.");
    assertThat(status(id, "FMB")).isEqualTo("APPROVED");
    assertThat(yearId(id, "FMB")).isEqualTo(y.getId());
    assertThat(status(id, "NIYAZ")).isEqualTo("WAITING");

    // A plain send-back touches only the Niyaz part, which has no year yet.
    ok(sendBack(niyazTreasurer, "NIYAZ", id, "Blurry photo", false));
    assertThat(status(id, "NIYAZ")).isEqualTo("SENT_BACK");
    assertThat(status(id, "FMB")).isEqualTo("APPROVED");
  }

  /** A year committed outside the test's transaction, so a second connection can close it; removed afterwards. */
  private Long committedYearId;

  @AfterTransaction
  void removeCommittedYear() throws Exception {
    if (committedYearId == null) return;
    try (Connection c = dataSource.getConnection();
        PreparedStatement ps = c.prepareStatement("DELETE FROM finance_years WHERE id = ?")) {
      c.setAutoCommit(true);
      ps.setLong(1, committedYearId);
      ps.executeUpdate();
    }
    committedYearId = null;
  }

  private long commitOpenFmbYear() throws Exception {
    try (Connection c = dataSource.getConnection();
        PreparedStatement ps = c.prepareStatement("INSERT INTO finance_years (department_id, label, starts_on, ends_on, "
            + "first_unit_rate, multi_unit_rate, status) VALUES (?, ?, ?, ?, 0, 0, 'OPEN') RETURNING id")) {
      c.setAutoCommit(true);
      ps.setLong(1, departments.findByCode("FMB").orElseThrow().getId());
      ps.setString(2, "T-CLOSING-" + TestData.nextIts());
      ps.setObject(3, LocalDate.now().minusDays(100));
      ps.setObject(4, LocalDate.now().plusDays(250));
      try (ResultSet rs = ps.executeQuery()) {
        rs.next();
        committedYearId = rs.getLong(1);
      }
    }
    return committedYearId;
  }

  /**
   * Runs `action` while a second connection is closing the year: it holds the year's row lock with
   * the status already CLOSED, and commits only once another session is waiting for a lock on the
   * years table (or `action` has returned without waiting). So `action` either took the year lock and
   * saw the year closed, or did not lock the year at all.
   */
  private MockHttpServletResponse whileTheYearCloses(long yearId, Callable<MockHttpServletResponse> action)
      throws Exception {
    try (Connection closer = dataSource.getConnection()) {
      closer.setAutoCommit(false);
      try (PreparedStatement lock = closer.prepareStatement("SELECT id FROM finance_years WHERE id = ? FOR UPDATE");
          PreparedStatement close = closer.prepareStatement("UPDATE finance_years SET status = 'CLOSED' WHERE id = ?")) {
        lock.setLong(1, yearId);
        lock.executeQuery().close();
        close.setLong(1, yearId);
        close.executeUpdate();
      }
      AtomicBoolean returned = new AtomicBoolean();
      CompletableFuture<Void> commit = CompletableFuture.runAsync(() -> {
        try (Connection watcher = dataSource.getConnection();
            PreparedStatement waiting = watcher.prepareStatement("SELECT count(*) FROM pg_stat_activity "
                + "WHERE wait_event_type = 'Lock' AND query ILIKE '%finance_years%'")) {
          watcher.setAutoCommit(true);
          long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
          while (!returned.get() && System.nanoTime() < deadline) {
            try (ResultSet rs = waiting.executeQuery()) {
              rs.next();
              if (rs.getLong(1) > 0) break;
            }
            Thread.sleep(10);
          }
          closer.commit();
        } catch (Exception e) {
          throw new IllegalStateException(e);
        }
      });
      try {
        return action.call();
      } finally {
        returned.set(true);
        commit.get(60, TimeUnit.SECONDS);
      }
    }
  }

  @Test
  void anApprovalWaitsForAYearBeingClosed_andThenRefuses() throws Exception {
    long yearId = commitOpenFmbYear();
    Person treasurer = who("FMB_TREASURER");
    long id = submit(who("SHOPPER"), receipt("20.00", fmb(null, "20.00")));
    List<Long> seen = waitingIds(id, "FMB");

    MockHttpServletResponse r = whileTheYearCloses(yearId, () -> approve(treasurer, "FMB", id, false, seen));
    assertThat(r.getStatus()).as(r.getContentAsString()).isEqualTo(409);
    assertThat(statuses(id)).containsExactly("WAITING");
    assertThat(yearId(id, "FMB")).isNull();
  }

  @Test
  void aFundPaidExpenseWaitsForAYearBeingClosed_andThenRefuses() throws Exception {
    long yearId = commitOpenFmbYear();
    Person treasurer = who("FMB_TREASURER");
    String store = "Closing Mart " + TestData.nextIts();
    String body = "{\"storeName\":\"" + store + "\",\"purchasedOn\":\"" + LocalDate.now() + "\",\"total\":12.00,"
        + "\"parts\":[" + fmb(null, "12.00") + "]}";

    MockHttpServletResponse r = whileTheYearCloses(yearId, () -> {
      MockMultipartHttpServletRequestBuilder req = multipart(HttpMethod.POST, "/api/finance/FMB/expenses/fund-paid");
      req.file(new MockMultipartFile("data", "", "application/json", body.getBytes(StandardCharsets.UTF_8)));
      req.cookie(data.session(treasurer));
      return mvc.perform(req).andReturn().getResponse();
    });
    assertThat(r.getStatus()).as(r.getContentAsString()).isEqualTo(409);
    assertThat(jdbc.queryForObject("SELECT count(*) FROM finance_receipts WHERE store_name = ?", Integer.class, store))
        .isZero();
  }
}
