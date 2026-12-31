package com.acme.rsvp.finance.expense;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

import javax.imageio.ImageIO;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockMultipartFile;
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
import com.acme.rsvp.service.EmailService;
import com.acme.rsvp.support.TestData;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;

/** Paying shoppers back, expenses the fund paid directly, and the lists and counts of the expense screens. */
class ExpensePayoutTest extends PostgresIntegrationTest {

  private static final byte[] JPEG = jpeg();
  private static final String CHANGED = "One of these has already been paid or changed. Refresh and try again.";

  @Autowired MockMvc mvc;
  @Autowired TestData data;
  @Autowired PersonRepository persons;
  @Autowired EventRepository events;
  @Autowired FinanceDepartmentRepository departments;
  @Autowired FinanceYearRepository years;
  @Autowired ExpenseCategoryRepository categories;
  @Autowired JdbcTemplate jdbc;
  @Autowired ObjectMapper json;
  @MockitoSpyBean EmailService email;
  @Autowired ExpenseNotifier notifier;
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

  private static String name(Person p) {
    return p.getFirstName() + " " + p.getLastName();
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

  private FinanceYear openYear(String fund) {
    return year(fund, LocalDate.now().minusDays(100), LocalDate.now().plusDays(250), FinanceYear.Status.OPEN);
  }

  private long category(String fund, String name) {
    long deptId = departments.findByCode(fund).orElseThrow().getId();
    return categories.findByDepartmentIdOrderByNameAsc(deptId).stream()
        .filter(c -> name.equals(c.getName())).findFirst().orElseThrow().getId();
  }

  private String fmb(Long eventId, String amount) {
    return part(eventId == null ? "FMB" : null, eventId, category("FMB", "Groceries"), null, amount);
  }

  private String niyaz(String amount) {
    return part("NIYAZ", null, category("NIYAZ", "Kitchen supplies"), null, amount);
  }

  private static String part(String fundCode, Long eventId, long categoryId, String description, String amount) {
    return "{\"fundCode\":" + (fundCode == null ? "null" : "\"" + fundCode + "\"")
        + ",\"eventId\":" + eventId + ",\"categoryId\":" + categoryId
        + ",\"description\":" + (description == null ? "null" : "\"" + description + "\"")
        + ",\"amount\":" + amount + "}";
  }

  private static String receipt(String total, String... parts) {
    return receipt(false, "Corner Grocer", total, parts);
  }

  private static String receipt(boolean noRepayment, String store, String total, String... parts) {
    return "{\"storeName\":\"" + store + "\",\"purchasedOn\":\"" + LocalDate.now() + "\",\"total\":" + total
        + ",\"noRepayment\":" + noRepayment + ",\"parts\":[" + String.join(",", parts) + "]}";
  }

  private static String fundPaid(String total, String... parts) {
    return "{\"storeName\":\"Bulk Mart\",\"purchasedOn\":\"" + LocalDate.now() + "\",\"total\":" + total
        + ",\"parts\":[" + String.join(",", parts) + "]}";
  }

  /* ---------------------------------------------------------------- calls */

  private MockHttpServletResponse sendMultipart(String path, Person actor, String body, byte[]... uploads)
      throws Exception {
    MockMultipartHttpServletRequestBuilder req = multipart(HttpMethod.POST, path);
    req.file(new MockMultipartFile("data", "", "application/json", body.getBytes(StandardCharsets.UTF_8)));
    for (byte[] u : uploads) req.file(new MockMultipartFile("files", "receipt", "application/octet-stream", u));
    req.cookie(data.session(actor));
    return mvc.perform(req).andReturn().getResponse();
  }

  private long submit(Person shopper, String body) throws Exception {
    return ok(sendMultipart("/api/expenses/receipts", shopper, body, JPEG)).get("id").asLong();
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

  /** Approves the fund's waiting lines of the receipt, as the review screen shows them. */
  private void approve(String fund, long receiptId) throws Exception {
    String ids = jdbc.queryForList("SELECT l.id FROM finance_expense_lines l JOIN finance_departments d "
        + "ON d.id = l.department_id WHERE l.receipt_id = ? AND d.code = ? AND l.status = 'WAITING' ORDER BY l.id",
        Long.class, receiptId, fund).stream().map(String::valueOf).collect(Collectors.joining(","));
    ok(finance(who(fund + "_TREASURER"), HttpMethod.POST, "/" + fund + "/expenses/receipts/" + receiptId + "/approve",
        "{\"useOpenYear\":false,\"lineIds\":[" + ids + "]}"));
  }

  /** A receipt of one FMB part, submitted and approved. */
  private long approvedFmb(Person shopper, String amount) throws Exception {
    long id = submit(shopper, receipt(amount, fmb(null, amount)));
    approve("FMB", id);
    return id;
  }

  private MockHttpServletResponse pay(Person treasurer, String fund, Person payee, List<Long> lineIds)
      throws Exception {
    return pay(treasurer, fund, payee, lineIds, "ZELLE");
  }

  private MockHttpServletResponse pay(Person treasurer, String fund, Person payee, List<Long> lineIds, String method)
      throws Exception {
    String ids = lineIds.stream().map(String::valueOf).collect(Collectors.joining(","));
    return finance(treasurer, HttpMethod.POST, "/" + fund + "/expenses/payouts",
        "{\"payeePersonId\":" + payee.getId() + ",\"lineIds\":[" + ids + "],\"paidOn\":\"" + LocalDate.now()
            + "\",\"method\":\"" + method + "\",\"reference\":\"Z-1001\"}");
  }

  private MockHttpServletResponse voidPayout(Person treasurer, String fund, long payoutId, String reason)
      throws Exception {
    return finance(treasurer, HttpMethod.POST, "/" + fund + "/expenses/payouts/" + payoutId + "/void",
        "{\"reason\":\"" + reason + "\"}");
  }

  private JsonNode ok(MockHttpServletResponse r) throws Exception {
    assertThat(r.getStatus()).as(r.getContentAsString()).isEqualTo(200);
    return json.readTree(r.getContentAsString());
  }

  /* ---------------------------------------------------------------- reading the database */

  private List<Long> lineIds(long... receiptIds) {
    List<Long> out = new ArrayList<>();
    for (long r : receiptIds) {
      out.addAll(jdbc.queryForList("SELECT id FROM finance_expense_lines WHERE receipt_id = ? ORDER BY id",
          Long.class, r));
    }
    return out;
  }

  private List<String> statuses(long receiptId) {
    return jdbc.queryForList("SELECT status FROM finance_expense_lines WHERE receipt_id = ? ORDER BY id",
        String.class, receiptId);
  }

  private int payouts(String fund) {
    return jdbc.queryForObject("SELECT count(*) FROM finance_payouts p JOIN finance_departments d "
        + "ON d.id = p.department_id WHERE d.code = ?", Integer.class, fund);
  }

  private void sql(String update, Object... args) {
    jdbc.update(update, args);
    entityManager.clear();
  }

  private static List<Long> receiptIdsOf(JsonNode rows) {
    List<Long> out = new ArrayList<>();
    rows.forEach(r -> out.add(r.get("receiptId").asLong()));
    return out;
  }

  /* ---------------------------------------------------------------- tests */

  @Test
  void toPayGroupsApprovedLinesByShopper() throws Exception {
    openYear("FMB");
    Person a = who("SHOPPER");
    Person b = who("SHOPPER");
    approvedFmb(a, "20.00");
    approvedFmb(a, "30.00");
    approvedFmb(b, "15.00");
    submit(a, receipt("10.00", fmb(null, "10.00")));
    long gift = submit(b, receipt(true, "Corner Grocer", "12.00", fmb(null, "12.00")));
    approve("FMB", gift);

    JsonNode toPay = ok(finance(who("FMB_TREASURER"), HttpMethod.GET, "/FMB/expenses/to-pay", null));
    assertThat(toPay).hasSize(2);
    JsonNode first = toPay.get(0);
    assertThat(first.get("personId").asLong()).isEqualTo(a.getId());
    assertThat(first.get("name").asText()).isEqualTo(name(a));
    assertThat(first.get("total").decimalValue()).isEqualByComparingTo("50.00");
    assertThat(first.get("receiptCount").asInt()).isEqualTo(2);
    assertThat(first.get("oldest").asText()).isEqualTo(LocalDate.now().toString());
    assertThat(first.get("lines")).hasSize(2);
    first.get("lines").forEach(l -> assertThat(l.get("status").asText()).isEqualTo("APPROVED"));
    JsonNode second = toPay.get(1);
    assertThat(second.get("personId").asLong()).isEqualTo(b.getId());
    assertThat(second.get("total").decimalValue()).isEqualByComparingTo("15.00");
    assertThat(second.get("lines")).hasSize(1);
  }

  @Test
  void onePayoutCoversManyReceipts_andTheShopperSeesPaid() throws Exception {
    openYear("FMB");
    Person shopper = who("SHOPPER");
    Person treasurer = who("FMB_TREASURER");
    long r1 = approvedFmb(shopper, "10.00");
    long r2 = approvedFmb(shopper, "20.00");
    long r3 = approvedFmb(shopper, "30.25");

    JsonNode payout = ok(pay(treasurer, "FMB", shopper, lineIds(r1, r2, r3)));
    assertThat(payout.get("amount").decimalValue()).isEqualByComparingTo("60.25");
    assertThat(payout.get("payeeName").asText()).isEqualTo(name(shopper));
    assertThat(payout.get("method").asText()).isEqualTo("ZELLE");
    assertThat(payout.get("reference").asText()).isEqualTo("Z-1001");
    assertThat(payout.get("voided").asBoolean()).isFalse();
    for (long r : new long[] {r1, r2, r3}) assertThat(statuses(r)).containsExactly("PAID");
    assertThat(jdbc.queryForList("SELECT DISTINCT payout_id FROM finance_expense_lines WHERE receipt_id IN (?,?,?)",
        Long.class, r1, r2, r3)).containsExactly(payout.get("id").asLong());

    JsonNode mine = ok(call(shopper, HttpMethod.GET, "/api/expenses/mine", null));
    assertThat(mine.get("approved").decimalValue()).isEqualByComparingTo("0");
    assertThat(mine.get("open")).isEmpty();
    assertThat(mine.get("done")).hasSize(3);
    mine.get("done").forEach(r -> {
      JsonNode line = r.get("lines").get(0);
      assertThat(line.get("status").asText()).isEqualTo("PAID");
      assertThat(line.get("paidOn").asText()).isEqualTo(LocalDate.now().toString());
    });

    assertThat(ok(finance(treasurer, HttpMethod.GET, "/FMB/expenses/to-pay", null))).isEmpty();
    JsonNode list = ok(finance(treasurer, HttpMethod.GET, "/FMB/expenses/payouts", null));
    assertThat(list).hasSize(1);
    assertThat(list.get(0).get("amount").decimalValue()).isEqualByComparingTo("60.25");
  }

  @Test
  void payingALineTwiceIsRefusedAndPaysNothing() throws Exception {
    openYear("FMB");
    Person shopper = who("SHOPPER");
    Person treasurer = who("FMB_TREASURER");
    long r1 = approvedFmb(shopper, "10.00");
    long r2 = approvedFmb(shopper, "20.00");
    ok(pay(treasurer, "FMB", shopper, lineIds(r1)));

    MockHttpServletResponse again = pay(treasurer, "FMB", shopper, lineIds(r1, r2));
    assertThat(again.getStatus()).isEqualTo(409);
    assertThat(again.getContentAsString()).contains(CHANGED);
    assertThat(payouts("FMB")).isEqualTo(1);
    assertThat(statuses(r2)).containsExactly("APPROVED");
  }

  @Test
  void aPayoutCannotMixPayeesOrFunds() throws Exception {
    openYear("FMB");
    openYear("NIYAZ");
    Person a = who("SHOPPER");
    Person b = who("SHOPPER");
    Person treasurer = who("FMB_TREASURER");
    long ra = approvedFmb(a, "10.00");
    long rb = approvedFmb(b, "20.00");
    long rn = submit(a, receipt("15.00", niyaz("15.00")));
    approve("NIYAZ", rn);
    long waiting = submit(a, receipt("5.00", fmb(null, "5.00")));

    MockHttpServletResponse mixed = pay(treasurer, "FMB", a, lineIds(ra, rb));
    assertThat(mixed.getStatus()).isEqualTo(409);
    assertThat(mixed.getContentAsString()).contains(CHANGED);
    assertThat(pay(treasurer, "FMB", a, lineIds(ra, rn)).getStatus()).isEqualTo(409);
    assertThat(pay(treasurer, "FMB", a, lineIds(ra, waiting)).getStatus()).isEqualTo(409);
    assertThat(pay(treasurer, "FMB", a, List.of(999_999_999L)).getStatus()).isEqualTo(409);
    assertThat(pay(treasurer, "FMB", a, lineIds(ra), "PAYPAL").getStatus()).isEqualTo(400);
    assertThat(payouts("FMB")).isZero();
    assertThat(statuses(ra)).containsExactly("APPROVED");
    assertThat(statuses(rn)).containsExactly("APPROVED");
  }

  @Test
  void voidingReturnsTheLinesToApproved() throws Exception {
    openYear("FMB");
    Person shopper = who("SHOPPER");
    Person treasurer = who("FMB_TREASURER");
    long r1 = approvedFmb(shopper, "10.00");
    long r2 = approvedFmb(shopper, "20.00");
    long payoutId = ok(pay(treasurer, "FMB", shopper, lineIds(r1, r2))).get("id").asLong();

    assertThat(voidPayout(treasurer, "FMB", payoutId, " ").getStatus()).isEqualTo(400);
    assertThat(statuses(r1)).containsExactly("PAID");

    JsonNode voided = ok(voidPayout(treasurer, "FMB", payoutId, "Sent to the wrong account"));
    assertThat(voided.get("voided").asBoolean()).isTrue();
    assertThat(voided.get("voidReason").asText()).isEqualTo("Sent to the wrong account");
    assertThat(statuses(r1)).containsExactly("APPROVED");
    assertThat(statuses(r2)).containsExactly("APPROVED");
    assertThat(jdbc.queryForObject("SELECT count(*) FROM finance_expense_lines WHERE receipt_id IN (?,?) "
        + "AND payout_id IS NOT NULL", Integer.class, r1, r2)).isZero();

    JsonNode toPay = ok(finance(treasurer, HttpMethod.GET, "/FMB/expenses/to-pay", null));
    assertThat(toPay).hasSize(1);
    assertThat(toPay.get(0).get("total").decimalValue()).isEqualByComparingTo("30.00");

    MockHttpServletResponse twice = voidPayout(treasurer, "FMB", payoutId, "Again");
    assertThat(twice.getStatus()).isEqualTo(409);
    assertThat(voidPayout(treasurer, "NIYAZ", payoutId, "Wrong fund").getStatus()).isEqualTo(403);
    assertThat(voidPayout(who("NIYAZ_TREASURER"), "NIYAZ", payoutId, "Wrong fund").getStatus()).isEqualTo(404);

    // The lines may be paid again.
    ok(pay(treasurer, "FMB", shopper, lineIds(r1, r2)));
    assertThat(statuses(r1)).containsExactly("PAID");
  }

  @Test
  void payingNeedsTheYearOpen() throws Exception {
    FinanceYear y = openYear("FMB");
    Person shopper = who("SHOPPER");
    Person treasurer = who("FMB_TREASURER");
    Person superAdmin = who("SUPER_ADMIN");
    long r1 = approvedFmb(shopper, "10.00");
    String close = "/FMB/years/" + y.getId() + "/close";

    MockHttpServletResponse refused = finance(superAdmin, HttpMethod.POST, close, null);
    assertThat(refused.getStatus()).isEqualTo(409);
    assertThat(refused.getContentAsString()).contains("1 approved expense in this year is not paid yet.");
    long r2 = approvedFmb(shopper, "20.00");
    assertThat(finance(superAdmin, HttpMethod.POST, close, null).getContentAsString())
        .contains("2 approved expenses in this year are not paid yet.");

    long payoutId = ok(pay(treasurer, "FMB", shopper, lineIds(r1, r2))).get("id").asLong();
    ok(finance(superAdmin, HttpMethod.POST, close, null));

    // Voiding would make the lines owed again in a closed year.
    assertThat(voidPayout(treasurer, "FMB", payoutId, "Wrong amount").getStatus()).isEqualTo(409);
    assertThat(statuses(r1)).containsExactly("PAID");

    // An approved line in a year closed behind the guard's back cannot be paid.
    FinanceYear next = year("FMB", LocalDate.now().minusDays(10), LocalDate.now().plusDays(10),
        FinanceYear.Status.OPEN);
    long r3 = approvedFmb(shopper, "30.00");
    sql("UPDATE finance_years SET status = 'CLOSED' WHERE id = ?", next.getId());
    MockHttpServletResponse closed = pay(treasurer, "FMB", shopper, lineIds(r3));
    assertThat(closed.getStatus()).isEqualTo(409);
    assertThat(statuses(r3)).containsExactly("APPROVED");
  }

  @Test
  void aFundPaidExpenseIsSettledAndOwedToNobody() throws Exception {
    FinanceYear y = openYear("FMB");
    Person treasurer = who("FMB_TREASURER");
    String path = "/api/finance/FMB/expenses/fund-paid";

    JsonNode dto = ok(sendMultipart(path, treasurer, fundPaid("80.00", fmb(null, "50.00"), fmb(null, "30.00"))));
    long id = dto.get("id").asLong();
    assertThat(dto.get("fundPaid").asBoolean()).isTrue();
    assertThat(dto.get("noRepayment").asBoolean()).isFalse();
    assertThat(dto.get("shopperId").asLong()).isEqualTo(treasurer.getId());
    assertThat(dto.get("files")).isEmpty();
    assertThat(statuses(id)).containsExactly("SETTLED", "SETTLED");
    assertThat(jdbc.queryForList("SELECT DISTINCT year_id FROM finance_expense_lines WHERE receipt_id = ?",
        Long.class, id)).containsExactly(y.getId());
    assertThat(jdbc.queryForObject("SELECT count(*) FROM finance_expense_lines WHERE receipt_id = ? "
        + "AND payee_person_id IS NULL AND reviewed_by = ?", Integer.class, id, treasurer.getId())).isEqualTo(2);
    assertThat(jdbc.queryForObject("SELECT count(*) FROM finance_audit_log WHERE entity = 'RECEIPT' "
        + "AND action = 'FUND_PAID' AND entity_id = ?", Integer.class, id)).isEqualTo(1);

    JsonNode withFile = ok(sendMultipart(path, treasurer, fundPaid("12.00", fmb(null, "12.00")), JPEG));
    assertThat(withFile.get("files")).hasSize(1);

    assertThat(ok(finance(treasurer, HttpMethod.GET, "/FMB/expenses/to-pay", null))).isEmpty();
    JsonNode rows = ok(finance(treasurer, HttpMethod.GET, "/FMB/expenses", null));
    assertThat(rows).hasSize(3);
    rows.forEach(r -> {
      assertThat(r.get("fundPaid").asBoolean()).isTrue();
      assertThat(r.get("status").asText()).isEqualTo("SETTLED");
      assertThat(r.get("yearLabel").asText()).isEqualTo(y.getLabel());
    });

    // Single fund: a part in another fund, or an event of the other fund's kind, is refused.
    assertThat(sendMultipart(path, treasurer, fundPaid("30.00", fmb(null, "20.00"), niyaz("10.00"))).getStatus())
        .isEqualTo(400);
    ThaaliEvent t = thaali(LocalDate.now().minusDays(1));
    openYear("NIYAZ");
    assertThat(sendMultipart("/api/finance/NIYAZ/expenses/fund-paid", who("NIYAZ_TREASURER"),
        fundPaid("20.00", fmb(t.getId(), "20.00"))).getStatus()).isEqualTo(400);
    assertThat(sendMultipart(path, treasurer, fundPaid("30.00", fmb(null, "20.00"))).getStatus()).isEqualTo(400);
    assertThat(sendMultipart(path, treasurer, fundPaid("30.00", fmb(null, "30.00")), JPEG, JPEG, JPEG, JPEG)
        .getStatus()).isEqualTo(400);
    assertThat(jdbc.queryForObject("SELECT count(*) FROM finance_receipts WHERE fund_paid", Integer.class))
        .isEqualTo(2);
  }

  @Test
  void aContributionNeverAppearsUnderToPay() throws Exception {
    openYear("FMB");
    Person shopper = who("SHOPPER");
    Person treasurer = who("FMB_TREASURER");
    long gift = submit(shopper, receipt(true, "Corner Grocer", "25.00", fmb(null, "25.00")));
    approve("FMB", gift);

    assertThat(ok(finance(treasurer, HttpMethod.GET, "/FMB/expenses/to-pay", null))).isEmpty();
    JsonNode rows = ok(finance(treasurer, HttpMethod.GET, "/FMB/expenses", null));
    assertThat(rows).hasSize(1);
    assertThat(rows.get(0).get("noRepayment").asBoolean()).isTrue();
    assertThat(rows.get(0).get("fundPaid").asBoolean()).isFalse();
    assertThat(rows.get(0).get("status").asText()).isEqualTo("SETTLED");
    assertThat(rows.get(0).get("shopperName").asText()).isEqualTo(name(shopper));
  }

  @Test
  void theListFiltersByYearStatusCategoryAndText() throws Exception {
    FinanceYear current = openYear("FMB");
    FinanceYear older = year("FMB", LocalDate.now().minusDays(500), LocalDate.now().minusDays(101),
        FinanceYear.Status.OPEN);
    Person a = who("SHOPPER");
    Person b = who("SHOPPER");
    Person treasurer = who("FMB_TREASURER");
    long groceries = approvedFmb(a, "20.00");
    ThaaliEvent past = thaali(LocalDate.now().minusDays(200));
    long old = submit(a, receipt("15.00", fmb(past.getId(), "15.00")));
    approve("FMB", old);
    long other = category("FMB", "Other");
    long waiting = submit(b, receipt(false, "Spice Bazaar", "8.00", part("FMB", null, other, "Tea lights", "8.00")));
    submit(b, receipt("9.00", niyaz("9.00")));

    String base = "/FMB/expenses";
    assertThat(receiptIdsOf(ok(finance(treasurer, HttpMethod.GET, base, null))))
        .containsExactlyInAnyOrder(groceries, old, waiting);
    assertThat(receiptIdsOf(ok(finance(treasurer, HttpMethod.GET, base + "?yearId=" + older.getId(), null))))
        .containsExactly(old);
    // A waiting line counts in no year yet: it lists under the year its date falls in.
    assertThat(receiptIdsOf(ok(finance(treasurer, HttpMethod.GET, base + "?yearId=" + current.getId(), null))))
        .containsExactlyInAnyOrder(groceries, waiting);
    long niyazYear = year("NIYAZ", LocalDate.now().minusDays(10), LocalDate.now().plusDays(10),
        FinanceYear.Status.OPEN).getId();
    assertThat(finance(treasurer, HttpMethod.GET, base + "?yearId=" + niyazYear, null).getStatus()).isEqualTo(404);
    assertThat(receiptIdsOf(ok(finance(treasurer, HttpMethod.GET, base + "?status=WAITING", null))))
        .containsExactly(waiting);
    assertThat(receiptIdsOf(ok(finance(treasurer, HttpMethod.GET, base + "?categoryId=" + other, null))))
        .containsExactly(waiting);
    assertThat(receiptIdsOf(ok(finance(treasurer, HttpMethod.GET, base + "?q=spice", null))))
        .containsExactly(waiting);
    assertThat(receiptIdsOf(ok(finance(treasurer, HttpMethod.GET, base + "?q=TEA LIGHT", null))))
        .containsExactly(waiting);
    assertThat(receiptIdsOf(ok(finance(treasurer, HttpMethod.GET, base + "?q=" + a.getLastName(), null))))
        .containsExactlyInAnyOrder(groceries, old);
    assertThat(receiptIdsOf(ok(finance(treasurer, HttpMethod.GET,
        base + "?status=APPROVED&yearId=" + current.getId(), null)))).containsExactly(groceries);
    assertThat(finance(treasurer, HttpMethod.GET, base + "?status=LOST", null).getStatus()).isEqualTo(400);

    JsonNode oldRow = ok(finance(treasurer, HttpMethod.GET, base + "?yearId=" + older.getId(), null)).get(0);
    assertThat(oldRow.get("eventLabel").asText()).startsWith("Thaali · ");
    assertThat(oldRow.get("expenseDate").asText()).isEqualTo(past.getEventDate().toString());
    assertThat(oldRow.get("categoryName").asText()).isEqualTo("Groceries");
    assertThat(oldRow.get("yearLabel").asText()).isEqualTo(older.getLabel());
    assertThat(oldRow.get("storeName").asText()).isEqualTo("Corner Grocer");
  }

  @Test
  void countsFeedTheBadges() throws Exception {
    openYear("FMB");
    Person a = who("SHOPPER");
    Person b = who("SHOPPER");
    submit(a, receipt("10.00", fmb(null, "10.00")));
    submit(b, receipt("30.00", fmb(null, "20.00"), niyaz("10.00")));
    submit(b, receipt("5.00", niyaz("5.00")));
    approvedFmb(a, "12.00");
    approvedFmb(a, "13.00");

    JsonNode counts = ok(finance(who("FMB_TREASURER"), HttpMethod.GET, "/FMB/expenses/counts", null));
    assertThat(counts.get("toReview").asLong()).isEqualTo(2);
    assertThat(counts.get("toPay").asLong()).isEqualTo(1);
  }

  @Test
  void secretaryAndJanabReadButDoNotPay() throws Exception {
    openYear("FMB");
    Person shopper = who("SHOPPER");
    long r = approvedFmb(shopper, "10.00");
    long payoutId = ok(pay(who("FMB_TREASURER"), "FMB", shopper, lineIds(r))).get("id").asLong();
    long r2 = approvedFmb(shopper, "20.00");

    for (String role : new String[] {"FMB_SECRETARY", "FMB_TAKHMEEN"}) {
      Person p = who(role);
      for (String path : new String[] {"/to-pay", "/payouts", "", "/counts"}) {
        assertThat(finance(p, HttpMethod.GET, "/FMB/expenses" + path, null).getStatus()).as(role + path)
            .isEqualTo(200);
      }
      assertThat(pay(p, "FMB", shopper, lineIds(r2)).getStatus()).as(role).isEqualTo(403);
      assertThat(voidPayout(p, "FMB", payoutId, "No").getStatus()).as(role).isEqualTo(403);
      assertThat(sendMultipart("/api/finance/FMB/expenses/fund-paid", p, fundPaid("10.00", fmb(null, "10.00")))
          .getStatus()).as(role).isEqualTo(403);
    }
    assertThat(finance(who("NIYAZ_TREASURER"), HttpMethod.GET, "/FMB/expenses/to-pay", null).getStatus())
        .isEqualTo(403);
    assertThat(statuses(r2)).containsExactly("APPROVED");
    assertThat(payouts("FMB")).isEqualTo(1);
  }

  @Test
  void auditRowsAreWritten() throws Exception {
    openYear("FMB");
    Person shopper = who("SHOPPER");
    Person treasurer = who("FMB_TREASURER");
    long r = approvedFmb(shopper, "10.00");
    long payoutId = ok(pay(treasurer, "FMB", shopper, lineIds(r))).get("id").asLong();
    ok(voidPayout(treasurer, "FMB", payoutId, "Paid twice by mistake"));

    long fmbId = departments.findByCode("FMB").orElseThrow().getId();
    List<String> actions = jdbc.queryForList("SELECT action FROM finance_audit_log WHERE entity = 'PAYOUT' "
        + "AND entity_id = ? AND department_id = ? ORDER BY id", String.class, payoutId, fmbId);
    assertThat(actions).containsExactly("CREATE", "VOID");
    List<String> bodies = jdbc.queryForList("SELECT coalesce(before_json, '') || coalesce(after_json, '') "
        + "FROM finance_audit_log WHERE entity = 'PAYOUT' AND entity_id = ?", String.class, payoutId);
    bodies.forEach(body -> assertThat(body).doesNotContain(shopper.getLastName()));
    assertThat(jdbc.queryForObject("SELECT actor_id FROM finance_audit_log WHERE entity = 'PAYOUT' "
        + "AND entity_id = ? AND action = 'CREATE'", Long.class, payoutId)).isEqualTo(treasurer.getId());
  }

  /* ---------------------------------------------------------------- payment records */

  private static byte[] png() throws Exception {
    BufferedImage image = new BufferedImage(120, 200, BufferedImage.TYPE_INT_RGB);
    image.getGraphics().fillRect(10, 10, 100, 180);
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    ImageIO.write(image, "png", out);
    return out.toByteArray();
  }

  /** A paid receipt with a real photo; returns the payout's id. */
  private long paid(Person shopper, Person treasurer) throws Exception {
    long id = ok(sendMultipart("/api/expenses/receipts", shopper, receipt("54.20", fmb(null, "54.20")), png()))
        .get("id").asLong();
    approve("FMB", id);
    return ok(pay(treasurer, "FMB", shopper, lineIds(id))).get("id").asLong();
  }

  @Test
  void aPaymentRecordIsAPdfOfThePaymentAndItsReceipts() throws Exception {
    openYear("FMB");
    Person shopper = who("SHOPPER");
    Person treasurer = who("FMB_TREASURER");
    long payout = paid(shopper, treasurer);

    MockHttpServletResponse r = finance(treasurer, HttpMethod.GET, "/FMB/expenses/payouts/" + payout + "/record", null);
    assertThat(r.getStatus()).isEqualTo(200);
    assertThat(r.getContentType()).isEqualTo("application/pdf");
    assertThat(r.getHeader("Content-Disposition")).contains("attachment").contains("fmb-payment-" + payout);
    assertThat(r.getHeader("Cache-Control")).contains("no-store");
    try (PDDocument doc = Loader.loadPDF(r.getContentAsByteArray())) {
      assertThat(doc.getNumberOfPages()).isEqualTo(2);
      String text = new PDFTextStripper().getText(doc);
      assertThat(text).contains("Payment record No. " + payout).contains(shopper.getLastName())
          .contains("Corner Grocer").contains("Groceries").contains("$54.20").contains("Zelle").contains("Z-1001")
          .contains(treasurer.getLastName()).contains("Receipt: Corner Grocer");
    }

    // The person paid may download their own; nobody else's; the other fund's treasurer may not.
    assertThat(call(shopper, HttpMethod.GET, "/api/expenses/payouts/" + payout + "/record", null).getStatus())
        .isEqualTo(200);
    assertThat(call(who("SHOPPER"), HttpMethod.GET, "/api/expenses/payouts/" + payout + "/record", null).getStatus())
        .isEqualTo(404);
    assertThat(finance(who("FMB_SECRETARY"), HttpMethod.GET, "/FMB/expenses/payouts/" + payout + "/record", null)
        .getStatus()).isEqualTo(200);
    assertThat(finance(who("NIYAZ_TREASURER"), HttpMethod.GET, "/FMB/expenses/payouts/" + payout + "/record", null)
        .getStatus()).isEqualTo(403);
    assertThat(finance(treasurer, HttpMethod.GET, "/NIYAZ/expenses/payouts/" + payout + "/record", null).getStatus())
        .isIn(403, 404);

    // The shopper's own list names the payment, so the screen can offer the record.
    JsonNode mine = ok(call(shopper, HttpMethod.GET, "/api/expenses/mine", null));
    assertThat(mine.get("done").get(0).get("lines").get(0).get("payoutId").asLong()).isEqualTo(payout);

    // Voided: its lines are no longer its own, so there is no record.
    ok(voidPayout(treasurer, "FMB", payout, "Paid twice"));
    assertThat(finance(treasurer, HttpMethod.GET, "/FMB/expenses/payouts/" + payout + "/record", null).getStatus())
        .isEqualTo(409);
  }

  @Test
  void aReceiptFileThatCannotBeReadDoesNotCostTheRecord() throws Exception {
    openYear("FMB");
    Person shopper = who("SHOPPER");
    Person treasurer = who("FMB_TREASURER");
    // The test JPEG is only a header: enough to be accepted, not enough to be drawn.
    long id = approvedFmb(shopper, "20.00");
    long payout = ok(pay(treasurer, "FMB", shopper, lineIds(id))).get("id").asLong();

    MockHttpServletResponse r = finance(treasurer, HttpMethod.GET, "/FMB/expenses/payouts/" + payout + "/record", null);
    assertThat(r.getStatus()).isEqualTo(200);
    try (PDDocument doc = Loader.loadPDF(r.getContentAsByteArray())) {
      assertThat(new PDFTextStripper().getText(doc)).contains("could not be shown");
    }
  }

  @Test
  void withEmailOffNothingIsSentAndThePaymentStands() throws Exception {
    openYear("FMB");
    Person shopper = who("SHOPPER");
    Person treasurer = who("FMB_TREASURER");
    long payout = paid(shopper, treasurer);

    JsonNode row = ok(finance(treasurer, HttpMethod.GET, "/FMB/expenses/payouts", null)).get(0);
    assertThat(row.get("recordEmailedAt").isNull()).isTrue();
    MockHttpServletResponse send = finance(treasurer, HttpMethod.POST, "/FMB/expenses/payouts/" + payout + "/email", "{}");
    assertThat(send.getStatus()).isEqualTo(409);
    assertThat(send.getContentAsString()).contains("Email is switched off");
    verify(email, never()).sendPrivateWithAttachment(any(), any(), any(), any(), any(), any(), any(), any());
  }

  @Test
  void thePaymentRecordIsEmailedToThePersonPaidAndTheFundsMailbox() throws Exception {
    openYear("FMB");
    Person shopper = who("SHOPPER");
    Person treasurer = who("FMB_TREASURER");
    Person superAdmin = who("SUPER_ADMIN");
    doReturn(true).when(email).isEnabled();
    doReturn(true).when(email).sendPrivateWithAttachment(any(), any(), any(), any(), any(), any(), any(), any());

    // Only the Super Admin sets the mailbox; it must be an email address.
    assertThat(finance(treasurer, HttpMethod.PUT, "/FMB/records-email", "{\"email\":\"records@example.test\"}").getStatus())
        .isEqualTo(403);
    assertThat(finance(superAdmin, HttpMethod.PUT, "/FMB/records-email", "{\"email\":\"not an address\"}").getStatus())
        .isEqualTo(400);
    JsonNode dept = ok(finance(superAdmin, HttpMethod.PUT, "/FMB/records-email", "{\"email\":\"records@example.test\"}"));
    assertThat(dept.get("recordsEmail").asText()).isEqualTo("records@example.test");
    assertThat(dept.get("emailOn").asBoolean()).isTrue();

    long payout = paid(shopper, treasurer);
    ArgumentCaptor<String> subject = ArgumentCaptor.forClass(String.class);
    ArgumentCaptor<String> body = ArgumentCaptor.forClass(String.class);
    ArgumentCaptor<byte[]> file = ArgumentCaptor.forClass(byte[].class);
    verify(email).sendPrivateWithAttachment(eq(shopper.getEmail()), eq("records@example.test"), subject.capture(),
        any(), body.capture(), eq("fmb-payment-" + payout + "-" + LocalDate.now() + ".pdf"), eq("application/pdf"),
        file.capture());
    assertThat(subject.getValue()).isEqualTo("FMB payment record No. " + payout).doesNotContain("$");
    assertThat(body.getValue()).contains("$54.20").contains("Zelle");
    assertThat(new String(file.getValue(), 0, 5, StandardCharsets.ISO_8859_1)).isEqualTo("%PDF-");

    JsonNode row = ok(finance(treasurer, HttpMethod.GET, "/FMB/expenses/payouts", null)).get(0);
    assertThat(row.get("recordEmailedAt").isNull()).isFalse();
    // Sending again by hand is allowed.
    ok(finance(treasurer, HttpMethod.POST, "/FMB/expenses/payouts/" + payout + "/email", "{}"));
    assertThat(finance(who("FMB_SECRETARY"), HttpMethod.POST, "/FMB/expenses/payouts/" + payout + "/email", "{}")
        .getStatus()).isEqualTo(403);

    // Voiding tells the same two places, with no file.
    ok(voidPayout(treasurer, "FMB", payout, "Paid twice"));
    verify(email).sendPrivateWithAttachment(eq(shopper.getEmail()), eq("records@example.test"),
        eq("FMB payment No. " + payout + " was voided"), any(), any(), isNull(), isNull(), isNull());
  }

  @Test
  void anEmailThatFailsNeverUndoesThePayment() throws Exception {
    openYear("FMB");
    Person shopper = who("SHOPPER");
    Person treasurer = who("FMB_TREASURER");
    doReturn(true).when(email).isEnabled();
    doReturn(false).when(email).sendPrivateWithAttachment(any(), any(), any(), any(), any(), any(), any(), any());

    long payout = paid(shopper, treasurer);
    JsonNode row = ok(finance(treasurer, HttpMethod.GET, "/FMB/expenses/payouts", null)).get(0);
    assertThat(row.get("id").asLong()).isEqualTo(payout);
    assertThat(row.get("voided").asBoolean()).isFalse();
    assertThat(row.get("recordEmailedAt").isNull()).isTrue();
    assertThat(finance(treasurer, HttpMethod.POST, "/FMB/expenses/payouts/" + payout + "/email", "{}").getStatus())
        .isEqualTo(409);
  }

  /* ---------------------------------------------------------------- notices */

  @Test
  void treasurersGetAMorningSummaryOfWhatIsWaiting() throws Exception {
    openYear("FMB");
    Person asha = who("SHOPPER");
    Person bilal = who("SHOPPER");
    Person treasurer = who("FMB_TREASURER");
    Person second = who("FMB_TREASURER");
    Person locked = who("FMB_TREASURER");
    locked.setAccountStatus(com.acme.rsvp.model.AccountStatus.LOCKED);
    persons.saveAndFlush(locked);
    Person niyazTreasurer = who("NIYAZ_TREASURER");
    submit(asha, receipt("20.00", fmb(null, "20.00")));
    submit(bilal, receipt(false, "Spice Bazaar", "8.00", fmb(null, "8.00")));
    approvedFmb(asha, "30.00");

    // Email off: nothing at all.
    assertThat(notifier.sendDailySummaries()).isZero();
    verify(email, never()).sendPrivate(any(), any(), any(), any());

    doReturn(true).when(email).isEnabled();
    doReturn(true).when(email).sendPrivate(any(), any(), any(), any());
    // Two treasurers here, and the one the approval helper made.
    assertThat(notifier.sendDailySummaries()).isEqualTo(3);

    ArgumentCaptor<String> subject = ArgumentCaptor.forClass(String.class);
    ArgumentCaptor<String> body = ArgumentCaptor.forClass(String.class);
    verify(email).sendPrivate(eq(treasurer.getEmail()), subject.capture(), any(), body.capture());
    verify(email).sendPrivate(eq(second.getEmail()), any(), any(), any());
    // Not to a locked account, the other fund's treasurer (nothing waits there) or a shopper.
    verify(email, never()).sendPrivate(eq(locked.getEmail()), any(), any(), any());
    verify(email, never()).sendPrivate(eq(niyazTreasurer.getEmail()), any(), any(), any());
    verify(email, times(3)).sendPrivate(any(), any(), any(), any());
    assertThat(subject.getValue()).isEqualTo("FMB: 2 receipts are waiting for your review");
    assertThat(body.getValue()).contains(asha.getLastName()).contains("Corner Grocer").contains(bilal.getLastName())
        .contains("Spice Bazaar").contains("1 person is also waiting to be paid")
        .contains("/admin/finance/fmb/expenses").doesNotContain("$").doesNotContain("20.00");
  }

  @Test
  void aShopperIsToldWhenTheirReceiptIsSentBack() throws Exception {
    Person shopper = who("SHOPPER");
    Person treasurer = who("FMB_TREASURER");
    long id = submit(shopper, receipt("20.00", fmb(null, "20.00")));
    doReturn(true).when(email).isEnabled();
    doReturn(true).when(email).sendPrivate(any(), any(), any(), any());

    ok(finance(treasurer, HttpMethod.POST, "/FMB/expenses/receipts/" + id + "/send-back",
        "{\"reason\":\"The photo is cut off\",\"wrongShare\":false,\"lineIds\":" + lineIds(id) + "}"));

    ArgumentCaptor<String> body = ArgumentCaptor.forClass(String.class);
    verify(email).sendPrivate(eq(shopper.getEmail()), eq("FMB: a receipt was sent back to you"), any(), body.capture());
    assertThat(body.getValue()).contains("Corner Grocer").contains("The photo is cut off").contains("/expenses")
        .doesNotContain("$").doesNotContain("20.00");
  }

  @Test
  void aSentBackNoticeThatFailsDoesNotUndoTheSendBack() throws Exception {
    Person shopper = who("SHOPPER");
    long id = submit(shopper, receipt("20.00", fmb(null, "20.00")));
    doReturn(true).when(email).isEnabled();
    doReturn(false).when(email).sendPrivate(any(), any(), any(), any());

    ok(finance(who("FMB_TREASURER"), HttpMethod.POST, "/FMB/expenses/receipts/" + id + "/send-back",
        "{\"reason\":\"Wrong date\",\"wrongShare\":false,\"lineIds\":" + lineIds(id) + "}"));
    assertThat(statuses(id)).containsExactly("SENT_BACK");
  }
}
