package com.acme.rsvp.finance.expense;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMultipartHttpServletRequestBuilder;
import org.springframework.web.multipart.MaxUploadSizeExceededException;

import com.acme.rsvp.exception.NotFoundException;
import com.acme.rsvp.finance.FinanceDepartmentRepository;
import com.acme.rsvp.model.Event;
import com.acme.rsvp.model.EventStatus;
import com.acme.rsvp.model.IngredientStore;
import com.acme.rsvp.model.NiyazEvent;
import com.acme.rsvp.model.Person;
import com.acme.rsvp.model.ThaaliEvent;
import com.acme.rsvp.repository.EventRepository;
import com.acme.rsvp.repository.IngredientStoreRepository;
import com.acme.rsvp.repository.PersonRepository;
import com.acme.rsvp.support.PostgresIntegrationTest;
import com.acme.rsvp.support.TestData;
import com.acme.rsvp.web.GlobalExceptionHandler;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;

/** A shopper submits, sees, fixes and withdraws receipts; the shopping lead reads everyone's. */
class ReceiptSubmitTest extends PostgresIntegrationTest {

  private static final byte[] JPEG = bytes(64, 0xFF, 0xD8, 0xFF, 0xE0);
  private static final byte[] PDF = "%PDF-1.4\n% test receipt\n".getBytes(StandardCharsets.ISO_8859_1);
  private static final byte[] HEIC = bytes(32, 0, 0, 0, 0x18, 'f', 't', 'y', 'p', 'h', 'e', 'i', 'c');

  @Autowired MockMvc mvc;
  @Autowired TestData data;
  @Autowired PersonRepository persons;
  @Autowired EventRepository events;
  @Autowired IngredientStoreRepository stores;
  @Autowired FinanceDepartmentRepository departments;
  @Autowired ExpenseCategoryRepository categories;
  @Autowired ReceiptRepository receipts;
  @Autowired ReceiptFileRepository files;
  @Autowired ReceiptFileStore fileStore;
  @Autowired JdbcTemplate jdbc;
  @PersistenceContext EntityManager entityManager;
  @Autowired ObjectMapper json;
  @Value("${app.receipts.dir}") String receiptsDir;

  private static byte[] bytes(int size, int... head) {
    byte[] b = new byte[size];
    for (int i = 0; i < head.length; i++) b[i] = (byte) head[i];
    return b;
  }

  private Person who(String... roles) {
    Person p = data.person(true, roles);
    p.setPasswordChangedAt(Instant.now());
    return persons.saveAndFlush(p);
  }

  private ThaaliEvent thaali(LocalDate on, EventStatus status) {
    ThaaliEvent e = new ThaaliEvent();
    return (ThaaliEvent) event(e, on, status);
  }

  private NiyazEvent niyaz(LocalDate on, EventStatus status) {
    NiyazEvent e = new NiyazEvent();
    e.setMiqaatName("Test miqaat");
    return (NiyazEvent) event(e, on, status);
  }

  private Event event(Event e, LocalDate on, EventStatus status) {
    e.setTitle("Test event");
    e.setEventDate(on);
    e.setStatus(status);
    e.setRegistrationOpenAt(OffsetDateTime.now().minusDays(60));
    e.setRegistrationCloseAt(OffsetDateTime.now().minusDays(59));
    return events.saveAndFlush(e);
  }

  private long category(String fund, String name) {
    long deptId = departments.findByCode(fund).orElseThrow().getId();
    return categories.findByDepartmentIdOrderByNameAsc(deptId).stream()
        .filter(c -> name.equals(c.getName())).findFirst().orElseThrow().getId();
  }

  private long system(String fund, String code) {
    long deptId = departments.findByCode(fund).orElseThrow().getId();
    return categories.findByDepartmentIdOrderByNameAsc(deptId).stream()
        .filter(c -> code.equals(c.getSystemCode())).findFirst().orElseThrow().getId();
  }

  private static String part(String fundCode, Long eventId, long categoryId, String description, String amount) {
    return "{\"fundCode\":" + (fundCode == null ? "null" : "\"" + fundCode + "\"")
        + ",\"eventId\":" + eventId + ",\"categoryId\":" + categoryId
        + ",\"description\":" + (description == null ? "null" : "\"" + description + "\"")
        + ",\"amount\":" + amount + "}";
  }

  private static String receipt(String total, String... parts) {
    return receipt("\"storeName\":\"Corner Grocer\"", LocalDate.now(), total, parts);
  }

  private static String receipt(String store, LocalDate purchasedOn, String total, String... parts) {
    return "{" + (store.isEmpty() ? "" : store + ",") + "\"purchasedOn\":\"" + purchasedOn + "\",\"total\":" + total
        + ",\"parts\":[" + String.join(",", parts) + "]}";
  }

  private MockHttpServletResponse send(HttpMethod method, String path, Person actor, String body, byte[]... uploads)
      throws Exception {
    MockMultipartHttpServletRequestBuilder req = multipart(method, "/api/expenses" + path);
    req.file(new MockMultipartFile("data", "", "application/json", body.getBytes(StandardCharsets.UTF_8)));
    for (byte[] u : uploads) req.file(new MockMultipartFile("files", "receipt", "application/octet-stream", u));
    req.cookie(data.session(actor));
    return mvc.perform(req).andReturn().getResponse();
  }

  private MockHttpServletResponse submit(Person actor, String body, byte[]... uploads) throws Exception {
    return send(HttpMethod.POST, "/receipts", actor, body, uploads);
  }

  private MockHttpServletResponse call(Person actor, HttpMethod method, String path) throws Exception {
    return mvc.perform(request(method, "/api/expenses" + path).cookie(data.session(actor))).andReturn().getResponse();
  }

  private JsonNode ok(MockHttpServletResponse r) throws Exception {
    assertThat(r.getStatus()).as(r.getContentAsString()).isEqualTo(200);
    return json.readTree(r.getContentAsString());
  }

  /** Changes lines behind the application's back, as Task 5's review would, and forgets cached rows. */
  private void sql(String update, Object... args) {
    jdbc.update(update, args);
    entityManager.clear();
  }

  private long fileId(JsonNode receipt) {
    return receipt.get("files").get(0).get("id").asLong();
  }

  @Test
  void aShopperSubmitsAOnePartReceipt() throws Exception {
    Person shopper = who("SHOPPER");
    ThaaliEvent t = thaali(LocalDate.now().minusDays(1), EventStatus.PUBLISHED);
    JsonNode dto = ok(submit(shopper,
        receipt("54.20", part(null, t.getId(), category("FMB", "Groceries"), null, "54.20")), JPEG));

    assertThat(dto.get("lines")).hasSize(1);
    JsonNode line = dto.get("lines").get(0);
    assertThat(line.get("status").asText()).isEqualTo("WAITING");
    assertThat(line.get("fundCode").asText()).isEqualTo("FMB");
    assertThat(line.get("eventId").asLong()).isEqualTo(t.getId());
    assertThat(line.get("eventLabel").asText()).startsWith("Thaali · ");
    assertThat(dto.get("storeName").asText()).isEqualTo("Corner Grocer");
    assertThat(dto.get("locked").asBoolean()).isFalse();
    assertThat(dto.get("files")).hasSize(1);
    assertThat(dto.get("files").get(0).get("contentType").asText()).isEqualTo("image/jpeg");
    assertThat(jdbc.queryForObject("SELECT expense_date FROM finance_expense_lines WHERE id = ?",
        LocalDate.class, line.get("id").asLong())).isEqualTo(t.getEventDate());
    assertThat(jdbc.queryForObject("SELECT payee_person_id FROM finance_expense_lines WHERE id = ?",
        Long.class, line.get("id").asLong())).isEqualTo(shopper.getId());

    JsonNode mine = ok(call(shopper, HttpMethod.GET, "/mine"));
    assertThat(mine.get("waiting").decimalValue()).isEqualByComparingTo("54.20");
    assertThat(mine.get("approved").decimalValue()).isEqualByComparingTo("0");
    assertThat(mine.get("open")).hasSize(1);
    assertThat(mine.get("done")).isEmpty();

    MockHttpServletResponse file = call(shopper, HttpMethod.GET, "/files/" + fileId(dto));
    assertThat(file.getStatus()).isEqualTo(200);
    assertThat(file.getContentType()).isEqualTo("image/jpeg");
    assertThat(file.getHeader("Cache-Control")).contains("private");
    assertThat(file.getContentAsByteArray()).isEqualTo(JPEG);
  }

  @Test
  void aMixedReceiptSplitsAcrossFunds() throws Exception {
    Person shopper = who("SHOPPER");
    ThaaliEvent t = thaali(LocalDate.now().minusDays(2), EventStatus.PUBLISHED);
    JsonNode dto = ok(submit(shopper, receipt("142.30",
        part(null, t.getId(), category("FMB", "Groceries"), null, "96.10"),
        part("NIYAZ", null, category("NIYAZ", "Kitchen supplies"), null, "46.20")), PDF));

    assertThat(dto.get("lines")).hasSize(2);
    List<String> funds = new ArrayList<>();
    dto.get("lines").forEach(l -> funds.add(l.get("fundCode").asText()));
    assertThat(funds).containsExactlyInAnyOrder("FMB", "NIYAZ");
    dto.get("lines").forEach(l -> {
      if ("NIYAZ".equals(l.get("fundCode").asText())) {
        assertThat(l.get("eventId").isNull()).isTrue();
        assertThat(l.get("amount").decimalValue()).isEqualByComparingTo("46.20");
      }
    });
  }

  @Test
  void partsMustAddUpToTheCent() throws Exception {
    Person shopper = who("SHOPPER");
    long groceries = category("FMB", "Groceries");
    assertThat(submit(shopper, receipt("100.00",
        part("FMB", null, groceries, null, "33.33"),
        part("FMB", null, groceries, null, "33.33"),
        part("FMB", null, groceries, null, "33.34")), JPEG).getStatus()).isEqualTo(200);

    MockHttpServletResponse off = submit(shopper, receipt("100.00",
        part("FMB", null, groceries, null, "33.33"),
        part("FMB", null, groceries, null, "33.33"),
        part("FMB", null, groceries, null, "33.33")), JPEG);
    assertThat(off.getStatus()).isEqualTo(400);
    assertThat(off.getContentAsString()).contains("The parts add up to $99.99, not $100.00.");

    assertThat(submit(shopper, receipt("12.345", part("FMB", null, groceries, null, "12.345")), JPEG).getStatus())
        .isEqualTo(400);
  }

  @Test
  void aReceiptNeedsAFile_aStoreAndASaneDate() throws Exception {
    Person shopper = who("SHOPPER");
    String one = part("FMB", null, category("FMB", "Groceries"), null, "20.00");
    assertThat(submit(shopper, receipt("20.00", one)).getStatus()).isEqualTo(400);
    assertThat(submit(shopper, receipt("", LocalDate.now(), "20.00", one), JPEG).getStatus()).isEqualTo(400);
    assertThat(submit(shopper, receipt("\"storeName\":\"Corner Grocer\"", LocalDate.now().plusDays(3), "20.00", one),
        JPEG).getStatus()).isEqualTo(400);
    assertThat(submit(shopper, receipt("20.00", one), JPEG, JPEG, PDF, JPEG).getStatus()).isEqualTo(400);

    IngredientStore s = new IngredientStore();
    s.setName("Test store " + TestData.nextIts());
    s = stores.saveAndFlush(s);
    JsonNode dto = ok(submit(shopper, receipt("\"storeId\":" + s.getId(), LocalDate.now(), "20.00", one), JPEG));
    assertThat(dto.get("storeName").asText()).isEqualTo(s.getName());
  }

  @Test
  void otherNeedsADescription_andCateringIsNotOffered() throws Exception {
    Person shopper = who("SHOPPER");
    long other = system("FMB", "OTHER");
    assertThat(submit(shopper, receipt("9.99", part("FMB", null, other, null, "9.99")), JPEG).getStatus())
        .isEqualTo(400);
    assertThat(submit(shopper, receipt("9.99", part("FMB", null, other, "Ice for the drinks", "9.99")), JPEG)
        .getStatus()).isEqualTo(200);
    assertThat(submit(shopper, receipt("9.99", part("FMB", null, system("FMB", "CATERING"), null, "9.99")), JPEG)
        .getStatus()).isEqualTo(400);

    JsonNode options = ok(call(shopper, HttpMethod.GET, "/options"));
    List<Long> offered = new ArrayList<>();
    options.get("funds").forEach(f -> f.get("categories").forEach(c -> offered.add(c.get("id").asLong())));
    assertThat(offered).contains(other, system("NIYAZ", "OTHER"))
        .doesNotContain(system("FMB", "CATERING"), system("FMB", "CLEANING"),
            system("NIYAZ", "CATERING"), system("NIYAZ", "CLEANING"));
  }

  @Test
  void optionsOfferRecentEventsOfBothKinds() throws Exception {
    Person shopper = who("SHOPPER");
    LocalDate today = LocalDate.now();
    ThaaliEvent recent = thaali(today.minusDays(10), EventStatus.PUBLISHED);
    NiyazEvent ahead = niyaz(today.plusDays(5), EventStatus.PUBLISHED);
    ThaaliEvent old = thaali(today.minusDays(40), EventStatus.PUBLISHED);
    NiyazEvent draft = niyaz(today.minusDays(1), EventStatus.DRAFT);
    ThaaliEvent cancelled = thaali(today.minusDays(3), EventStatus.CANCELLED);

    JsonNode options = ok(call(shopper, HttpMethod.GET, "/options"));
    List<Long> listed = new ArrayList<>();
    options.get("events").forEach(e -> listed.add(e.get("id").asLong()));
    assertThat(listed).contains(recent.getId(), ahead.getId(), cancelled.getId())
        .doesNotContain(old.getId(), draft.getId());
    options.get("events").forEach(e -> {
      long id = e.get("id").asLong();
      if (id == cancelled.getId()) assertThat(e.get("cancelled").asBoolean()).isTrue();
      if (id == ahead.getId()) {
        assertThat(e.get("fundCode").asText()).isEqualTo("NIYAZ");
        assertThat(e.get("label").asText()).startsWith("Niyaz · ");
      }
      if (id == recent.getId()) assertThat(e.get("fundCode").asText()).isEqualTo("FMB");
    });
    assertThat(listed.indexOf(ahead.getId())).isLessThan(listed.indexOf(recent.getId()));
    assertThat(options.get("funds").findValuesAsText("code")).contains("FMB", "NIYAZ");

    JsonNode older = ok(call(shopper, HttpMethod.GET, "/options?older=true"));
    assertThat(older.get("events").findValuesAsText("id")).contains(String.valueOf(old.getId()));
  }

  /* ---------------------------------------------------------------- the fund's own options */

  private MockHttpServletResponse fundOptions(Person actor, String fund, String query) throws Exception {
    return mvc.perform(request(HttpMethod.GET, "/api/finance/" + fund + "/expenses/options" + query)
        .cookie(data.session(actor))).andReturn().getResponse();
  }

  private static List<Long> ids(JsonNode list) {
    List<Long> out = new ArrayList<>();
    list.forEach(n -> out.add(n.get("id").asLong()));
    return out;
  }

  @Test
  void anFmbTreasurerGetsThaalisAndFmbCategoriesOnly() throws Exception {
    LocalDate today = LocalDate.now();
    ThaaliEvent recent = thaali(today.minusDays(10), EventStatus.PUBLISHED);
    ThaaliEvent old = thaali(today.minusDays(40), EventStatus.PUBLISHED);
    ThaaliEvent draft = thaali(today.minusDays(2), EventStatus.DRAFT);
    NiyazEvent niyaz = niyaz(today.minusDays(3), EventStatus.PUBLISHED);

    JsonNode options = ok(fundOptions(who("FMB_TREASURER"), "FMB", ""));
    assertThat(ids(options.get("events"))).contains(recent.getId())
        .doesNotContain(old.getId(), draft.getId(), niyaz.getId());
    options.get("events").forEach(e -> assertThat(e.get("fundCode").asText()).isEqualTo("FMB"));
    assertThat(ids(options.get("categories"))).contains(category("FMB", "Groceries"), system("FMB", "OTHER"))
        .doesNotContain(category("NIYAZ", "Kitchen supplies"), system("NIYAZ", "OTHER"),
            system("FMB", "CATERING"), system("FMB", "CLEANING"));
    assertThat(options.get("stores")).isNotNull();

    JsonNode older = ok(fundOptions(who("FMB_TREASURER"), "FMB", "?older=true"));
    assertThat(ids(older.get("events"))).contains(old.getId()).doesNotContain(niyaz.getId());
  }

  @Test
  void aNiyazTreasurerGetsNiyazEventsOnly_andIsRefusedOnFmb() throws Exception {
    LocalDate today = LocalDate.now();
    ThaaliEvent thaali = thaali(today.minusDays(4), EventStatus.PUBLISHED);
    NiyazEvent niyaz = niyaz(today.plusDays(5), EventStatus.PUBLISHED);
    Person treasurer = who("NIYAZ_TREASURER");

    JsonNode options = ok(fundOptions(treasurer, "NIYAZ", ""));
    assertThat(ids(options.get("events"))).contains(niyaz.getId()).doesNotContain(thaali.getId());
    assertThat(ids(options.get("categories"))).contains(category("NIYAZ", "Kitchen supplies"))
        .doesNotContain(category("FMB", "Groceries"));

    assertThat(fundOptions(treasurer, "FMB", "").getStatus()).isEqualTo(403);
  }

  @Test
  void anFmbSecretaryMayReadTheFundOptions() throws Exception {
    ThaaliEvent t = thaali(LocalDate.now().minusDays(1), EventStatus.PUBLISHED);
    JsonNode options = ok(fundOptions(who("FMB_SECRETARY"), "FMB", ""));
    assertThat(ids(options.get("events"))).contains(t.getId());
  }

  @Test
  void onlyShoppersSubmit_andAdminsAreRefused() throws Exception {
    String body = receipt("5.00", part("FMB", null, category("FMB", "Groceries"), null, "5.00"));
    assertThat(submit(who("USER"), body, JPEG).getStatus()).isEqualTo(403);
    assertThat(submit(who("ADMIN"), body, JPEG).getStatus()).isEqualTo(403);
    Person lead = who("SHOPPING_COORDINATOR");
    assertThat(submit(lead, body, JPEG).getStatus()).isEqualTo(403);
    assertThat(call(lead, HttpMethod.GET, "/team").getStatus()).isEqualTo(200);
    assertThat(submit(who("SUPER_ADMIN"), body, JPEG).getStatus()).isEqualTo(200);
  }

  @Test
  void aShopperCannotReachAnotherShoppersReceiptOrFile() throws Exception {
    Person owner = who("SHOPPER");
    Person other = who("SHOPPER");
    String body = receipt("8.00", part("FMB", null, category("FMB", "Groceries"), null, "8.00"));
    JsonNode dto = ok(submit(owner, body, JPEG));
    long id = dto.get("id").asLong();

    assertThat(send(HttpMethod.PUT, "/receipts/" + id, other, body, JPEG).getStatus()).isEqualTo(404);
    assertThat(call(other, HttpMethod.DELETE, "/receipts/" + id).getStatus()).isEqualTo(404);
    assertThat(call(other, HttpMethod.GET, "/files/" + fileId(dto)).getStatus()).isEqualTo(404);
    assertThat(receipts.findById(id)).isPresent();
  }

  @Test
  void theLeadSeesEveryonesReceipts() throws Exception {
    Person a = who("SHOPPER");
    Person b = who("SHOPPER");
    String body = receipt("7.50", part("FMB", null, category("FMB", "Groceries"), null, "7.50"));
    long ra = ok(submit(a, body, JPEG)).get("id").asLong();
    JsonNode rb = ok(submit(b, body, PDF));

    Person lead = who("SHOPPING_COORDINATOR");
    JsonNode team = ok(call(lead, HttpMethod.GET, "/team"));
    assertThat(team.findValuesAsText("id")).contains(String.valueOf(ra), rb.get("id").asText());
    JsonNode onlyB = ok(call(lead, HttpMethod.GET, "/team?shopperId=" + b.getId() + "&status=WAITING"));
    assertThat(onlyB).hasSize(1);
    assertThat(onlyB.get(0).get("shopperId").asLong()).isEqualTo(b.getId());
    assertThat(call(lead, HttpMethod.GET, "/files/" + fileId(rb)).getStatus()).isEqualTo(200);

    assertThat(call(a, HttpMethod.GET, "/team").getStatus()).isEqualTo(403);
  }

  @Test
  void withdrawRemovesTheReceiptAndItsFiles() throws Exception {
    Person shopper = who("SHOPPER");
    JsonNode dto = ok(submit(shopper,
        receipt("11.00", part("FMB", null, category("FMB", "Groceries"), null, "11.00")), JPEG));
    long id = dto.get("id").asLong();
    String key = files.findById(fileId(dto)).orElseThrow().getStorageKey();
    assertThat(fileStore.read(key)).isEqualTo(JPEG);

    assertThat(call(shopper, HttpMethod.DELETE, "/receipts/" + id).getStatus()).isEqualTo(204);
    assertThatThrownBy(() -> fileStore.read(key)).isInstanceOf(NotFoundException.class);
    assertThat(receipts.findById(id)).isEmpty();
    JsonNode mine = ok(call(shopper, HttpMethod.GET, "/mine"));
    assertThat(mine.get("open")).isEmpty();
    assertThat(mine.get("done")).isEmpty();
  }

  @Test
  void anApprovedReceiptCannotBeWithdrawn_andOnlyItsSentBackPartsChange() throws Exception {
    Person shopper = who("SHOPPER");
    long groceries = category("FMB", "Groceries");
    long kitchen = category("NIYAZ", "Kitchen supplies");
    JsonNode dto = ok(submit(shopper, receipt("50.00",
        part("FMB", null, groceries, null, "30.00"),
        part("NIYAZ", null, kitchen, null, "20.00")), JPEG));
    long id = dto.get("id").asLong();
    long fileId = fileId(dto);
    sql("UPDATE finance_expense_lines SET status = 'APPROVED' WHERE receipt_id = ? AND amount = 30.00", id);

    assertThat(call(shopper, HttpMethod.DELETE, "/receipts/" + id).getStatus()).isEqualTo(409);
    String keep = ",\"keepFileIds\":[" + fileId + "]}";
    String same = receipt("50.00", part("NIYAZ", null, kitchen, null, "20.00"));
    // Approved and nothing sent back: nothing may change.
    assertThat(send(HttpMethod.PUT, "/receipts/" + id, shopper,
        same.substring(0, same.length() - 1) + keep).getStatus()).isEqualTo(409);

    sql("UPDATE finance_expense_lines SET status = 'SENT_BACK', sent_back_reason = 'Wrong fund' "
        + "WHERE receipt_id = ? AND amount = 20.00", id);
    String resplit = receipt("50.00",
        part("NIYAZ", null, kitchen, null, "15.00"), part("FMB", null, groceries, null, "5.00"));
    JsonNode fixed = ok(send(HttpMethod.PUT, "/receipts/" + id, shopper,
        resplit.substring(0, resplit.length() - 1) + keep));
    assertThat(fixed.get("lines")).hasSize(3);
    assertThat(fixed.get("lines").findValuesAsText("status")).containsExactlyInAnyOrder("APPROVED", "WAITING", "WAITING");
    assertThat(fixed.get("locked").asBoolean()).isTrue();

    // The total of a locked receipt cannot change.
    sql("UPDATE finance_expense_lines SET status = 'SENT_BACK' WHERE receipt_id = ? AND status = 'WAITING'", id);
    String bigger = receipt("60.00", part("NIYAZ", null, kitchen, null, "30.00"));
    assertThat(send(HttpMethod.PUT, "/receipts/" + id, shopper,
        bigger.substring(0, bigger.length() - 1) + keep).getStatus()).isEqualTo(400);
  }

  @Test
  void anUnlockedReceiptCanChangeEverything() throws Exception {
    Person shopper = who("SHOPPER");
    long groceries = category("FMB", "Groceries");
    JsonNode dto = ok(submit(shopper, receipt("10.00", part("FMB", null, groceries, null, "10.00")), JPEG));
    long id = dto.get("id").asLong();
    String oldKey = files.findById(fileId(dto)).orElseThrow().getStorageKey();

    String body = receipt("\"storeName\":\"Other Grocer\"", LocalDate.now().minusDays(1), "12.00",
        part("NIYAZ", null, category("NIYAZ", "Groceries"), null, "12.00"));
    JsonNode changed = ok(send(HttpMethod.PUT, "/receipts/" + id, shopper,
        body.substring(0, body.length() - 1) + ",\"keepFileIds\":[]}", PDF));
    assertThat(changed.get("total").decimalValue()).isEqualByComparingTo("12.00");
    assertThat(changed.get("storeName").asText()).isEqualTo("Other Grocer");
    assertThat(changed.get("lines")).hasSize(1);
    assertThat(changed.get("lines").get(0).get("fundCode").asText()).isEqualTo("NIYAZ");
    assertThat(changed.get("files")).hasSize(1);
    assertThat(changed.get("files").get(0).get("contentType").asText()).isEqualTo("application/pdf");
    assertThatThrownBy(() -> fileStore.read(oldKey)).isInstanceOf(NotFoundException.class);
  }

  @Test
  void aWrongFileTypeStoresNothing() throws Exception {
    Person shopper = who("SHOPPER");
    long before = receipts.count();
    long onDisk = filesOnDisk();
    MockHttpServletResponse r = submit(shopper,
        receipt("6.00", part("FMB", null, category("FMB", "Groceries"), null, "6.00")), JPEG, HEIC);
    assertThat(r.getStatus()).isEqualTo(400);
    assertThat(r.getContentAsString())
        .contains("That file type is not supported. Use a photo (JPEG or PNG) or a PDF.");
    assertThat(receipts.count()).isEqualTo(before);
    assertThat(filesOnDisk()).isEqualTo(onDisk);
  }

  private long filesOnDisk() throws Exception {
    Path root = Path.of(receiptsDir);
    if (!Files.exists(root)) return 0;
    try (Stream<Path> s = Files.walk(root)) {
      return s.filter(Files::isRegularFile).count();
    }
  }

  @Test
  void noPasswordChangeIsNeededForMyExpenses() throws Exception {
    Person shopper = data.person(true, "SHOPPER");
    assertThat(shopper.getPasswordChangedAt()).isNull();
    assertThat(call(shopper, HttpMethod.GET, "/mine").getStatus()).isEqualTo(200);
  }

  /**
   * The approval guard. update and withdraw load the receipt through findByIdForUpdate, so the line
   * statuses they check cannot change before they act; here a line is approved before the call and
   * neither a full rewrite nor a withdraw may touch it.
   */
  @Test
  void anApprovedLineIsNeverReplacedOrDeleted() throws Exception {
    Person shopper = who("SHOPPER");
    long groceries = category("FMB", "Groceries");
    JsonNode dto = ok(submit(shopper, receipt("25.00", part("FMB", null, groceries, null, "25.00")), JPEG));
    long id = dto.get("id").asLong();
    long lineId = dto.get("lines").get(0).get("id").asLong();
    sql("UPDATE finance_expense_lines SET status = 'APPROVED' WHERE id = ?", lineId);

    String rewrite = receipt("\"storeName\":\"Other Grocer\"", LocalDate.now(), "30.00",
        part("NIYAZ", null, category("NIYAZ", "Groceries"), null, "30.00"));
    assertThat(send(HttpMethod.PUT, "/receipts/" + id, shopper, rewrite, PDF).getStatus()).isEqualTo(409);
    assertThat(call(shopper, HttpMethod.DELETE, "/receipts/" + id).getStatus()).isEqualTo(409);

    entityManager.clear();
    assertThat(jdbc.queryForList("SELECT id, status, amount FROM finance_expense_lines WHERE receipt_id = ?", id))
        .hasSize(1)
        .first().satisfies(row -> {
          assertThat(((Number) row.get("id")).longValue()).isEqualTo(lineId);
          assertThat(row.get("status")).isEqualTo("APPROVED");
          assertThat((java.math.BigDecimal) row.get("amount")).isEqualByComparingTo("25.00");
        });
    assertThat(receipts.findById(id)).isPresent();
  }

  @Test
  void anOversizeFileGetsThePlainMessage() throws Exception {
    Person shopper = who("SHOPPER");
    long before = receipts.count();
    long onDisk = filesOnDisk();
    byte[] big = bytes(5 * 1024 * 1024 + 1, 0xFF, 0xD8, 0xFF, 0xE0);
    MockHttpServletResponse r = submit(shopper,
        receipt("6.00", part("FMB", null, category("FMB", "Groceries"), null, "6.00")), big);
    assertThat(r.getStatus()).isEqualTo(400);
    assertThat(r.getContentAsString()).contains("That file is larger than 5 MB.");
    assertThat(receipts.count()).isEqualTo(before);
    assertThat(filesOnDisk()).isEqualTo(onDisk);

    // Past Spring's own multipart limit the request never reaches the service; the answer reads the same.
    ResponseEntity<Map<String, String>> tooLarge =
        new GlobalExceptionHandler().handleTooLarge(new MaxUploadSizeExceededException(6L * 1024 * 1024));
    assertThat(tooLarge.getStatusCode().value()).isEqualTo(400);
    assertThat(tooLarge.getBody()).containsEntry("error", "That file is larger than 5 MB.");
  }
}
