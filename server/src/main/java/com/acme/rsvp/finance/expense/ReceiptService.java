package com.acme.rsvp.finance.expense;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.text.NumberFormat;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.multipart.MultipartFile;

import com.acme.rsvp.exception.ConflictException;
import com.acme.rsvp.exception.ForbiddenException;
import com.acme.rsvp.exception.NotFoundException;
import com.acme.rsvp.finance.FinanceAccess;
import com.acme.rsvp.finance.FinanceAccess.Capability;
import com.acme.rsvp.finance.FinanceAuditService;
import com.acme.rsvp.finance.FinanceDepartment;
import com.acme.rsvp.finance.FinanceDepartmentRepository;
import com.acme.rsvp.finance.expense.ExpenseDtos.CategoryDto;
import com.acme.rsvp.finance.expense.ExpenseDtos.EventOption;
import com.acme.rsvp.finance.expense.ExpenseDtos.FileDto;
import com.acme.rsvp.finance.expense.ExpenseDtos.FundOption;
import com.acme.rsvp.finance.expense.ExpenseDtos.FundOptionsDto;
import com.acme.rsvp.finance.expense.ExpenseDtos.ClaimLineDto;
import com.acme.rsvp.finance.expense.ExpenseDtos.FundPaidRequest;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.acme.rsvp.finance.expense.ExpenseDtos.LineDto;
import com.acme.rsvp.finance.expense.ExpenseDtos.MineDto;
import com.acme.rsvp.finance.expense.ExpenseDtos.OptionsDto;
import com.acme.rsvp.finance.expense.ExpenseDtos.PartRequest;
import com.acme.rsvp.finance.expense.ExpenseDtos.ReceiptDto;
import com.acme.rsvp.finance.expense.ExpenseDtos.SaveReceiptRequest;
import com.acme.rsvp.finance.expense.ExpenseDtos.StoreOption;
import com.acme.rsvp.finance.expense.ExpenseLine.Status;
import com.acme.rsvp.model.Event;
import com.acme.rsvp.model.EventStatus;
import com.acme.rsvp.model.IngredientStore;
import com.acme.rsvp.model.Person;
import com.acme.rsvp.model.ThaaliEvent;
import com.acme.rsvp.model.NiyazEvent;
import com.acme.rsvp.repository.EventRepository;
import com.acme.rsvp.repository.IngredientStoreRepository;
import com.acme.rsvp.repository.PersonRepository;
import com.acme.rsvp.service.ProtectedRoleGuard;

/**
 * A shopper's receipts: submit, see, fix when sent back, withdraw. The shopping lead reads everyone's.
 *
 * <p>The "changed your password" rule of the finance screens does not apply here, so this class
 * never calls FinanceAccess.require; it only asks FinanceAccess.has whether a finance role may see a
 * fund's receipt.
 */
@Service
@Transactional
public class ReceiptService {

  static final String ENTITY = "RECEIPT";
  static final String SHOPPER = "SHOPPER";
  static final String SHOPPING_COORDINATOR = "SHOPPING_COORDINATOR";
  static final int MAX_FILES = 3;

  /** How a thaali or niyaz is named in lists, e.g. "Thaali · Sat, Dec 19". */
  private static final DateTimeFormatter LABEL_DATE = DateTimeFormatter.ofPattern("EEE, MMM d", Locale.US);
  private static final Set<Status> LOCKING = Set.of(Status.APPROVED, Status.SETTLED, Status.PAID, Status.DECLINED);
  private static final Set<Status> FINISHED = Set.of(Status.PAID, Status.SETTLED, Status.DECLINED);

  /** The most NUMERIC(10,2) holds. */
  private static final BigDecimal MAX_AMOUNT = new BigDecimal("99999999.99");

  /** The receipt fields every save checks, after the store is resolved. */
  private record Header(Long storeId, String storeName, LocalDate purchasedOn, BigDecimal total) {}

  /** One checked part, ready to become a line. Also used by the treasurer's re-split. */
  record Part(FinanceDepartment fund, Long eventId, ExpenseCategory category, String description,
      BigDecimal amount, LocalDate expenseDate) {}

  /** A file's bytes and type, for the file endpoint. */
  public record FileContent(String contentType, byte[] bytes) {}

  private final ReceiptRepository receipts;
  private final ReceiptFileRepository files;
  private final ExpenseLineRepository lines;
  private final PayoutRepository payouts;
  private final ExpenseCategoryRepository categoryRepo;
  private final ExpenseCategoryService categories;
  private final FinanceDepartmentRepository departments;
  private final EventRepository events;
  private final IngredientStoreRepository stores;
  private final PersonRepository persons;
  private final ReceiptFileStore fileStore;
  private final FinanceAccess access;
  private final ProtectedRoleGuard guard;
  private final FinanceAuditService audit;
  private final ObjectMapper json;

  public ReceiptService(ReceiptRepository receipts, ReceiptFileRepository files, ExpenseLineRepository lines,
      PayoutRepository payouts, ExpenseCategoryRepository categoryRepo, ExpenseCategoryService categories,
      FinanceDepartmentRepository departments, EventRepository events, IngredientStoreRepository stores,
      PersonRepository persons, ReceiptFileStore fileStore, FinanceAccess access, ProtectedRoleGuard guard,
      FinanceAuditService audit, ObjectMapper json) {
    this.receipts = receipts;
    this.files = files;
    this.lines = lines;
    this.payouts = payouts;
    this.categoryRepo = categoryRepo;
    this.categories = categories;
    this.departments = departments;
    this.events = events;
    this.stores = stores;
    this.persons = persons;
    this.fileStore = fileStore;
    this.access = access;
    this.guard = guard;
    this.audit = audit;
    this.json = json;
  }

  /* ---------------------------------------------------------------- reading */

  /** Stores, each fund's categories (most used first) and recent thaalis and niyaz, newest first. */
  @Transactional(readOnly = true)
  public OptionsDto options(Person actor, boolean older) {
    requireShopper(actor);
    List<FundOption> funds = new ArrayList<>();
    for (FinanceDepartment d : departments.findByActiveTrueOrderByNameAsc()) {
      List<CategoryDto> offered = offeredCategories(d);
      if (!offered.isEmpty()) funds.add(new FundOption(d.getCode(), d.getName(), offered));
    }
    return new OptionsDto(storeOptions(), funds, eventOptions(older));
  }

  /**
   * The same choices for one fund's treasurer or secretary: stores, this fund's categories and only
   * this fund's kind of event (thaalis for FMB, niyaz for Niyaz). Only reads, so it takes no lock.
   */
  @Transactional(readOnly = true)
  public FundOptionsDto fundOptions(Person actor, String dept, boolean older) {
    FinanceDepartment d = access.require(actor, dept, Capability.EXPENSE_READ);
    List<EventOption> fundEvents = eventOptions(older).stream()
        .filter(e -> d.getCode().equals(e.fundCode()))
        .toList();
    return new FundOptionsDto(storeOptions(), offeredCategories(d), fundEvents);
  }

  private List<StoreOption> storeOptions() {
    return stores.findAllByActiveTrueOrderByDisplayOrderAscNameAsc().stream()
        .map(s -> new StoreOption(s.getId(), s.getName()))
        .toList();
  }

  /** A fund's categories a receipt part may use: active, never Catering or Cleaning, most used first. */
  private List<CategoryDto> offeredCategories(FinanceDepartment d) {
    Map<Long, Long> uses = lines.countUsesByCategory(d.getId()).stream()
        .collect(Collectors.toMap(ExpenseLineRepository.CategoryUse::getCategoryId,
            ExpenseLineRepository.CategoryUse::getUses));
    return categoryRepo.findByDepartmentIdOrderByNameAsc(d.getId()).stream()
        .filter(ReceiptService::offeredOnReceipts)
        .map(c -> ExpenseCategoryService.toDto(c, uses.getOrDefault(c.getId(), 0L)))
        .sorted(Comparator.comparingLong(CategoryDto::uses).reversed())
        .toList();
  }

  /** Thaalis and niyaz from 30 days back (365 when `older`) to 14 days ahead, not drafts, newest first. */
  private List<EventOption> eventOptions(boolean older) {
    LocalDate today = LocalDate.now();
    return events
        .findByEventDateBetweenAndStatusNotOrderByEventDateDescIdDesc(
            today.minusDays(older ? 365 : 30), today.plusDays(14), EventStatus.DRAFT)
        .stream()
        .filter(e -> e instanceof ThaaliEvent || e instanceof NiyazEvent)
        .map(e -> new EventOption(e.getId(), e instanceof ThaaliEvent ? "THAALI" : "NIYAZ", eventLabel(e),
            e.getEventDate(), e.getStatus() == EventStatus.CANCELLED, fundCodeFor(e)))
        .toList();
  }

  /** The caller's own receipts, newest first, and what they are owed. */
  @Transactional(readOnly = true)
  public MineDto mine(Person actor) {
    requireShopper(actor);
    List<ReceiptDto> all = toDtos(receipts.findBySubmittedByAndFundPaidFalseOrderByIdDesc(actor.getId()));
    BigDecimal waiting = BigDecimal.ZERO.setScale(2);
    BigDecimal approved = BigDecimal.ZERO.setScale(2);
    List<ReceiptDto> open = new ArrayList<>();
    List<ReceiptDto> done = new ArrayList<>();
    for (ReceiptDto r : all) {
      boolean finished = r.lines().stream().allMatch(l -> FINISHED.contains(Status.valueOf(l.status())));
      (finished ? done : open).add(r);
      // A contribution is never owed to the shopper.
      if (r.noRepayment()) continue;
      for (LineDto l : r.lines()) {
        if (Status.WAITING.name().equals(l.status())) waiting = waiting.add(l.amount());
        if (Status.APPROVED.name().equals(l.status())) approved = approved.add(l.amount());
      }
    }
    return new MineDto(waiting, approved, open, done);
  }

  /**
   * Every shopper's receipts, newest first. `status` keeps receipts with a line in that status. An
   * expense the fund paid is the fund's record, not a shopper's receipt, so it is never listed.
   */
  @Transactional(readOnly = true)
  public List<ReceiptDto> team(Person actor, String status, Long shopperId) {
    if (actor == null || !(guard.isSuperAdmin(actor) || actor.getRoles().contains(SHOPPING_COORDINATOR))) {
      throw new ForbiddenException("Only the shopping coordinator can see the team's receipts.");
    }
    Status wanted = null;
    if (status != null && !status.isBlank()) {
      try {
        wanted = Status.valueOf(status.trim());
      } catch (IllegalArgumentException e) {
        throw new IllegalArgumentException("Choose a status from the list.");
      }
    }
    List<Receipt> list = shopperId == null ? receipts.findByFundPaidFalseOrderByIdDesc()
        : receipts.findBySubmittedByAndFundPaidFalseOrderByIdDesc(shopperId);
    String wantedName = wanted == null ? null : wanted.name();
    return toDtos(list).stream()
        .filter(r -> wantedName == null || r.lines().stream().anyMatch(l -> wantedName.equals(l.status())))
        .toList();
  }

  /** A receipt file's bytes. A file the caller may not see is "not found", as if it did not exist. */
  @Transactional(readOnly = true)
  public FileContent file(Person actor, Long fileId) {
    ReceiptFile f = files.findById(fileId).orElseThrow(() -> new NotFoundException("File not found"));
    Receipt r = receipts.findById(f.getReceiptId()).orElseThrow(() -> new NotFoundException("File not found"));
    if (!maySee(actor, r)) throw new NotFoundException("File not found");
    return new FileContent(f.getContentType(), fileStore.read(f.getStorageKey()));
  }

  /**
   * Who may see a receipt: a Super Admin; the person who submitted it and the shopping lead, unless
   * the fund paid it (then it is the fund's record, not a shopper's receipt); and anyone who may read
   * expenses of a fund the receipt has a line in, once they have changed the default password, as
   * the finance screens require.
   */
  @Transactional(readOnly = true)
  public boolean maySee(Person actor, Receipt r) {
    if (actor == null) return false;
    if (guard.isSuperAdmin(actor)) return true;
    if (!r.isFundPaid()) {
      if (Objects.equals(r.getSubmittedBy(), actor.getId())) return true;
      if (actor.getRoles().contains(SHOPPING_COORDINATOR)) return true;
    }
    if (actor.getPasswordChangedAt() == null) return false;
    Set<Long> fundIds = lines.findByReceiptIdOrderByIdAsc(r.getId()).stream()
        .map(ExpenseLine::getDepartmentId).collect(Collectors.toSet());
    return departments.findAllById(fundIds).stream()
        .anyMatch(d -> access.has(actor, d, Capability.EXPENSE_READ));
  }

  /* ---------------------------------------------------------------- changing */

  /** Saves a new receipt with its files. Every line starts WAITING. */
  public ReceiptDto submit(Person actor, SaveReceiptRequest req, List<MultipartFile> uploads) {
    requireShopper(actor);
    if (req == null) throw new IllegalArgumentException("Fill in the receipt details.");
    Header h = header(req);
    List<Part> parts = parts(req.parts(), h.purchasedOn());
    requireAddsUp(parts, h.total());
    List<MultipartFile> newFiles = present(uploads);
    String noFileReason = requireFiles(newFiles.size(), req.noFileReason());

    List<ReceiptFile> saved = saveFiles(newFiles);
    Receipt r = new Receipt();
    r.setSubmittedBy(actor.getId());
    apply(r, h, req);
    r.setNoFileReason(noFileReason);
    receipts.save(r);
    attach(r, saved);
    addLines(r, actor.getId(), parts);

    ReceiptDto after = toDto(r);
    auditEach(funds(after), r.getId(), "CREATE", null, after, actor);
    return after;
  }

  /**
   * Fixes a receipt. Before any part is approved everything may change. After that only the parts
   * sent back, and the note, may: those parts are replaced, and the new ones must add up to what the
   * other parts leave. The store, date, total, files and repayment choice the form sends are then
   * ignored, so a store renamed or retired since never blocks the fix.
   */
  public ReceiptDto update(Person actor, Long id, SaveReceiptRequest req, List<MultipartFile> uploads) {
    requireShopper(actor);
    Receipt r = own(actor, id);
    if (req == null) throw new IllegalArgumentException("Fill in the receipt details.");
    List<ExpenseLine> current = lines.findByReceiptIdOrderByIdAsc(r.getId());
    boolean locked = locked(current);
    List<ExpenseLine> sentBack = current.stream().filter(l -> l.getStatus() == Status.SENT_BACK).toList();
    if (locked && sentBack.isEmpty()) {
      throw new ConflictException("This receipt has been approved and can no longer be changed.");
    }

    Header h = null;
    List<Part> parts;
    List<ExpenseLine> replaced;
    List<MultipartFile> newFiles = List.of();
    List<ReceiptFile> removed = List.of();
    String noFileReason = null;
    if (locked) {
      parts = parts(req.parts(), r.getPurchasedOn());
      BigDecimal kept = current.stream().filter(l -> l.getStatus() != Status.SENT_BACK)
          .map(ExpenseLine::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
      requireAddsUp(parts, r.getTotal().subtract(kept));
      replaced = sentBack;
    } else {
      List<ReceiptFile> existing = files.findByReceiptIdOrderByIdAsc(r.getId());
      Set<Long> keepIds = req.keepFileIds() == null
          ? existing.stream().map(ReceiptFile::getId).collect(Collectors.toSet())
          : new HashSet<>(req.keepFileIds());
      Set<Long> existingIds = existing.stream().map(ReceiptFile::getId).collect(Collectors.toSet());
      if (!existingIds.containsAll(keepIds)) {
        throw new IllegalArgumentException("Choose files that belong to this receipt.");
      }
      newFiles = present(uploads);
      h = header(req);
      parts = parts(req.parts(), h.purchasedOn());
      requireAddsUp(parts, h.total());
      noFileReason = requireFiles(keepIds.size() + newFiles.size(), req.noFileReason());
      replaced = current;
      removed = existing.stream().filter(f -> !keepIds.contains(f.getId())).toList();
    }

    ReceiptDto before = toDto(r);
    List<ReceiptFile> saved = saveFiles(newFiles);
    if (locked) {
      r.setNote(blankToNull(req.note()));
    } else {
      apply(r, h, req);
      r.setNoFileReason(noFileReason);
      // The shopper has restated the whole claim: this is now what they claim.
      r.setShopperClaim(null);
    }
    r.setUpdatedAt(OffsetDateTime.now());
    receipts.save(r);

    lines.deleteAll(replaced);
    lines.flush();
    addLines(r, r.getSubmittedBy(), parts);

    files.deleteAll(removed);
    attach(r, saved);
    files.flush();
    deleteAfterCommit(removed);

    ReceiptDto after = toDto(r);
    Set<String> touched = new LinkedHashSet<>(funds(before));
    touched.addAll(funds(after));
    auditEach(touched, r.getId(), "UPDATE", before, after, actor);
    return after;
  }

  /** Removes a receipt nobody has approved yet, with its files. */
  public void withdraw(Person actor, Long id) {
    requireShopper(actor);
    Receipt r = own(actor, id);
    List<ExpenseLine> current = lines.findByReceiptIdOrderByIdAsc(r.getId());
    boolean withdrawable = current.stream()
        .allMatch(l -> l.getStatus() == Status.WAITING || l.getStatus() == Status.SENT_BACK);
    if (!withdrawable) {
      throw new ConflictException("Part of this receipt is approved or paid, so it cannot be withdrawn.");
    }
    ReceiptDto before = toDto(r);
    List<ReceiptFile> fileRows = files.findByReceiptIdOrderByIdAsc(r.getId());
    lines.deleteAll(current);
    files.deleteAll(fileRows);
    receipts.delete(r);
    receipts.flush();
    deleteAfterCommit(fileRows);
    auditEach(funds(before), r.getId(), "WITHDRAW", before, null, actor);
  }

  /**
   * Saves the receipt of an expense the fund paid directly, recorded by its treasurer, with its
   * files (none is fine). The caller has checked the parts; they must add up to the total. The
   * caller adds the lines.
   */
  Receipt saveFundPaid(Person actor, FundPaidRequest req, List<Part> parts, List<MultipartFile> uploads) {
    Header h = header(req.storeId(), req.storeName(), req.purchasedOn(), req.total());
    requireAddsUp(parts, h.total());
    List<MultipartFile> newFiles = present(uploads);
    if (newFiles.size() > MAX_FILES) throw new IllegalArgumentException("A receipt can have at most 3 files.");

    List<ReceiptFile> saved = saveFiles(newFiles);
    Receipt r = new Receipt();
    r.setSubmittedBy(actor.getId());
    r.setStoreId(h.storeId());
    r.setStoreName(h.storeName());
    r.setPurchasedOn(h.purchasedOn());
    r.setTotal(h.total());
    r.setNote(blankToNull(req.note()));
    r.setFundPaid(true);
    receipts.save(r);
    attach(r, saved);
    return r;
  }

  /* ---------------------------------------------------------------- shapes */

  @Transactional(readOnly = true)
  public ReceiptDto toDto(Receipt r) {
    return toDtos(List.of(r)).get(0);
  }

  /** Builds many receipts at once, with one query per related table. */
  @Transactional(readOnly = true)
  public List<ReceiptDto> toDtos(List<Receipt> list) {
    if (list.isEmpty()) return List.of();
    Set<Long> ids = list.stream().map(Receipt::getId).collect(Collectors.toSet());
    Map<Long, List<ExpenseLine>> linesBy = lines.findByReceiptIdInOrderByIdAsc(ids).stream()
        .collect(Collectors.groupingBy(ExpenseLine::getReceiptId));
    Map<Long, List<ReceiptFile>> filesBy = files.findByReceiptIdInOrderByIdAsc(ids).stream()
        .collect(Collectors.groupingBy(ReceiptFile::getReceiptId));
    List<ExpenseLine> allLines = linesBy.values().stream().flatMap(List::stream).toList();

    Map<Long, Person> people = byId(persons.findAllById(
        list.stream().map(Receipt::getSubmittedBy).collect(Collectors.toSet())), Person::getId);
    Map<Long, Event> eventsById = byId(events.findAllById(
        allLines.stream().map(ExpenseLine::getEventId).filter(Objects::nonNull).collect(Collectors.toSet())),
        Event::getId);
    Map<Long, ExpenseCategory> cats = byId(categoryRepo.findAllById(
        allLines.stream().map(ExpenseLine::getCategoryId).collect(Collectors.toSet())), ExpenseCategory::getId);
    Map<Long, FinanceDepartment> funds = byId(departments.findAllById(
        allLines.stream().map(ExpenseLine::getDepartmentId).collect(Collectors.toSet())), FinanceDepartment::getId);
    Map<Long, Payout> paid = byId(payouts.findAllById(
        allLines.stream().map(ExpenseLine::getPayoutId).filter(Objects::nonNull).collect(Collectors.toSet())),
        Payout::getId);

    List<ReceiptDto> out = new ArrayList<>();
    for (Receipt r : list) {
      List<ExpenseLine> ls = linesBy.getOrDefault(r.getId(), List.of());
      List<LineDto> lineDtos = ls.stream().map(l -> {
        FinanceDepartment d = funds.get(l.getDepartmentId());
        Event e = l.getEventId() == null ? null : eventsById.get(l.getEventId());
        ExpenseCategory c = cats.get(l.getCategoryId());
        Payout p = l.getPayoutId() == null ? null : paid.get(l.getPayoutId());
        return new LineDto(l.getId(), d == null ? null : d.getCode(), d == null ? null : d.getName(),
            l.getEventId(), e == null ? null : eventLabel(e), e != null && e.getStatus() == EventStatus.CANCELLED,
            l.getCategoryId(), c == null ? null : c.getName(), l.getDescription(), l.getAmount(),
            l.getStatus().name(), l.getSentBackReason(),
            l.getStatus() == Status.PAID && p != null ? p.getPaidOn() : null, l.getDeclinedReason(),
            l.getStatus() == Status.PAID ? l.getPayoutId() : null);
      }).toList();
      List<FileDto> fileDtos = filesBy.getOrDefault(r.getId(), List.of()).stream()
          .map(f -> new FileDto(f.getId(), f.getContentType(), f.getSizeBytes()))
          .toList();
      Person shopper = people.get(r.getSubmittedBy());
      out.add(new ReceiptDto(r.getId(), r.getSubmittedBy(),
          shopper == null ? null : shopper.getFirstName() + " " + shopper.getLastName(),
          r.getStoreName(), r.getPurchasedOn(), r.getTotal(), r.getNote(), r.isNoRepayment(), r.isFundPaid(),
          locked(ls), lineDtos, fileDtos, r.getCreatedAt().toInstant(), r.getNoFileReason(),
          readClaim(r.getShopperClaim())));
    }
    return out;
  }

  /** The parts of a receipt as a claim to keep, from the receipt as it reads now. */
  String claimOf(ReceiptDto r) {
    List<ClaimLineDto> claim = r.lines().stream()
        .map(l -> new ClaimLineDto(l.fundCode(), l.fundName(), l.eventLabel(), l.categoryName(), l.description(),
            l.amount()))
        .toList();
    try {
      return json.writeValueAsString(claim);
    } catch (JsonProcessingException e) {
      throw new IllegalStateException("Could not keep the shopper's claim", e);
    }
  }

  private List<ClaimLineDto> readClaim(String stored) {
    if (stored == null) return null;
    try {
      return json.readValue(stored, new TypeReference<List<ClaimLineDto>>() {});
    } catch (JsonProcessingException e) {
      return null;
    }
  }

  /* ---------------------------------------------------------------- helpers */

  private void requireShopper(Person actor) {
    if (actor == null || !(guard.isSuperAdmin(actor) || actor.getRoles().contains(SHOPPER))) {
      throw new ForbiddenException("Only shoppers can use My expenses.");
    }
  }

  /**
   * The caller's own receipt, with its row locked until the transaction ends, so a treasurer cannot
   * approve a line between this check of the line statuses and the change that follows it.
   * Another person's receipt is "not found", or refused when they may see it.
   */
  private Receipt own(Person actor, Long id) {
    Receipt r = receipts.findByIdForUpdate(id).orElseThrow(() -> new NotFoundException("Receipt not found"));
    // An expense the fund paid is the fund's record, not a shopper's receipt.
    if (r.isFundPaid()) throw new NotFoundException("Receipt not found");
    if (Objects.equals(r.getSubmittedBy(), actor.getId())) return r;
    if (maySee(actor, r)) {
      throw new ForbiddenException("Only the person who submitted this receipt can change it.");
    }
    throw new NotFoundException("Receipt not found");
  }

  private Header header(SaveReceiptRequest req) {
    return header(req.storeId(), req.storeName(), req.purchasedOn(), req.total());
  }

  private Header header(Long storeId, String storeName, LocalDate purchasedOn, BigDecimal rawTotal) {
    BigDecimal total = money(rawTotal);
    if (total.signum() <= 0) throw new IllegalArgumentException("The total must be more than zero.");
    // A day's grace, because the server's clock may be a few hours ahead of the shopper's.
    if (purchasedOn.isAfter(LocalDate.now().plusDays(1))) {
      throw new IllegalArgumentException("The purchase date cannot be in the future.");
    }
    if (storeId != null) {
      IngredientStore s = stores.findById(storeId)
          .orElseThrow(() -> new IllegalArgumentException("Choose a store from the list."));
      return new Header(s.getId(), s.getName(), purchasedOn, total);
    }
    String typed = blankToNull(storeName);
    if (typed == null) throw new IllegalArgumentException("Choose a store or type its name.");
    return new Header(null, typed, purchasedOn, total);
  }

  List<Part> parts(List<PartRequest> requests, LocalDate purchasedOn) {
    Map<String, FinanceDepartment> fundsByCode = new HashMap<>();
    List<Part> out = new ArrayList<>();
    for (PartRequest p : requests) {
      BigDecimal amount = money(p.amount());
      if (amount.signum() <= 0) throw new IllegalArgumentException("Each part must be more than zero.");
      String code;
      LocalDate expenseDate;
      if (p.eventId() != null) {
        Event e = events.findById(p.eventId())
            .filter(ev -> ev.getStatus() != EventStatus.DRAFT)
            .filter(ev -> ev instanceof ThaaliEvent || ev instanceof NiyazEvent)
            .orElseThrow(() -> new IllegalArgumentException("Choose a thaali or niyaz from the list."));
        code = fundCodeFor(e);
        expenseDate = e.getEventDate();
      } else {
        code = blankToNull(p.fundCode());
        if (code == null) throw new IllegalArgumentException("Choose a fund for each part.");
        expenseDate = purchasedOn;
      }
      FinanceDepartment fund = fundsByCode.computeIfAbsent(code, c -> departments.findByCode(c)
          .filter(FinanceDepartment::isActive)
          .orElseThrow(() -> new IllegalArgumentException("Choose a fund for each part.")));
      ExpenseCategory category = categories.requireUsable(fund, p.categoryId());
      String description = blankToNull(p.description());
      if (ExpenseCategory.OTHER.equals(category.getSystemCode()) && description == null) {
        throw new IllegalArgumentException("Say what a part in Other was for.");
      }
      out.add(new Part(fund, p.eventId(), category, description, amount, expenseDate));
    }
    return out;
  }

  static void requireAddsUp(List<Part> parts, BigDecimal expected) {
    BigDecimal sum = parts.stream().map(Part::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
    if (sum.compareTo(expected) != 0) {
      NumberFormat dollars = NumberFormat.getCurrencyInstance(Locale.US);
      throw new IllegalArgumentException(
          "The parts add up to " + dollars.format(sum) + ", not " + dollars.format(expected) + ".");
    }
  }

  /**
   * A receipt needs a photo or PDF, or the reason it has none. Returns the reason to keep: the one
   * given when there is no file, null when there is one (a reason left over from before is dropped).
   */
  private static String requireFiles(int count, String noFileReason) {
    if (count > MAX_FILES) throw new IllegalArgumentException("A receipt can have at most 3 files.");
    if (count > 0) return null;
    String reason = blankToNull(noFileReason);
    if (reason == null) {
      throw new IllegalArgumentException("Add a photo or PDF of the receipt, or say why there is none.");
    }
    return reason;
  }

  /** At scale 2. More than two decimals is refused, never rounded; so is more than NUMERIC(10,2) holds. */
  private static BigDecimal money(BigDecimal v) {
    if (v.stripTrailingZeros().scale() > 2) {
      throw new IllegalArgumentException("Amounts can have at most two decimal places.");
    }
    if (v.compareTo(MAX_AMOUNT) > 0) {
      throw new IllegalArgumentException("An amount can be at most $99,999,999.99.");
    }
    return v.setScale(2);
  }

  private void apply(Receipt r, Header h, SaveReceiptRequest req) {
    r.setStoreId(h.storeId());
    r.setStoreName(h.storeName());
    r.setPurchasedOn(h.purchasedOn());
    r.setTotal(h.total());
    r.setNote(blankToNull(req.note()));
    r.setNoRepayment(req.noRepayment());
  }

  /** Saves one WAITING line per part, in the parts' order, and returns them. */
  List<ExpenseLine> addLines(Receipt r, Long payeeId, List<Part> parts) {
    List<ExpenseLine> out = new ArrayList<>();
    for (Part p : parts) {
      ExpenseLine l = new ExpenseLine();
      l.setDepartmentId(p.fund().getId());
      l.setReceiptId(r.getId());
      l.setSource(ExpenseLine.Source.RECEIPT);
      l.setEventId(p.eventId());
      l.setCategoryId(p.category().getId());
      l.setDescription(p.description());
      l.setAmount(p.amount());
      l.setStatus(Status.WAITING);
      l.setPayeePersonId(payeeId);
      l.setExpenseDate(p.expenseDate());
      out.add(lines.save(l));
    }
    return out;
  }

  private void attach(Receipt r, List<ReceiptFile> saved) {
    for (ReceiptFile f : saved) {
      f.setReceiptId(r.getId());
      files.save(f);
    }
  }

  /**
   * Writes the uploads to disk before any row is saved. If one is refused, those already written
   * are removed at once; if the transaction later fails, all of them are.
   */
  private List<ReceiptFile> saveFiles(List<MultipartFile> uploads) {
    List<ReceiptFile> saved = new ArrayList<>();
    try {
      for (MultipartFile u : uploads) {
        ReceiptFileStore.Stored s = fileStore.save(u.getBytes());
        ReceiptFile f = new ReceiptFile();
        f.setStorageKey(s.storageKey());
        f.setContentType(s.contentType());
        f.setSizeBytes(s.sizeBytes());
        String name = u.getOriginalFilename();
        f.setOriginalName(name == null || name.isBlank() ? null : name.length() > 200 ? name.substring(0, 200) : name);
        saved.add(f);
      }
    } catch (IOException | RuntimeException e) {
      saved.forEach(f -> deleteQuietly(f.getStorageKey()));
      if (e instanceof IOException io) throw new UncheckedIOException("Could not read the uploaded file", io);
      throw (RuntimeException) e;
    }
    if (!saved.isEmpty() && TransactionSynchronizationManager.isSynchronizationActive()) {
      List<String> keys = saved.stream().map(ReceiptFile::getStorageKey).toList();
      TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
        @Override
        public void afterCompletion(int status) {
          if (status != STATUS_COMMITTED) keys.forEach(ReceiptService.this::deleteQuietly);
        }
      });
    }
    return saved;
  }

  /**
   * Deletes these files' bytes once the transaction has committed. If it rolls back, their rows come
   * back, so the bytes must still be there.
   */
  private void deleteAfterCommit(List<ReceiptFile> gone) {
    if (gone.isEmpty()) return;
    List<String> keys = gone.stream().map(ReceiptFile::getStorageKey).toList();
    if (!TransactionSynchronizationManager.isSynchronizationActive()) {
      keys.forEach(this::deleteQuietly);
      return;
    }
    TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
      @Override
      public void afterCommit() {
        keys.forEach(ReceiptService.this::deleteQuietly);
      }
    });
  }

  private void deleteQuietly(String key) {
    try {
      fileStore.delete(key);
    } catch (RuntimeException ignored) {
      // Best effort: an orphan file costs disk space, not correctness.
    }
  }

  /** One audit entry per fund the receipt touches, since the audit trail is kept per fund. */
  private void auditEach(Set<String> fundCodes, Long receiptId, String action, Object before, Object after,
      Person actor) {
    for (String code : fundCodes) {
      departments.findByCode(code).ifPresent(d -> audit.record(d, ENTITY, receiptId, action, before, after, actor));
    }
  }

  private static Set<String> funds(ReceiptDto r) {
    return r.lines().stream().map(LineDto::fundCode).filter(Objects::nonNull)
        .collect(Collectors.toCollection(LinkedHashSet::new));
  }

  private static boolean locked(List<ExpenseLine> ls) {
    return ls.stream().anyMatch(l -> LOCKING.contains(l.getStatus()));
  }

  private static boolean offeredOnReceipts(ExpenseCategory c) {
    return c.isActive() && !ExpenseCategory.CATERING.equals(c.getSystemCode())
        && !ExpenseCategory.CLEANING.equals(c.getSystemCode());
  }

  /** A thaali is paid from FMB, a niyaz from the Niyaz fund. */
  private static String fundCodeFor(Event e) {
    return e instanceof ThaaliEvent ? "FMB" : "NIYAZ";
  }

  static String eventLabel(Event e) {
    return (e instanceof ThaaliEvent ? "Thaali" : "Niyaz") + " · " + LABEL_DATE.format(e.getEventDate());
  }

  private static List<MultipartFile> present(List<MultipartFile> uploads) {
    return uploads == null ? List.of() : uploads.stream().filter(f -> f != null && !f.isEmpty()).toList();
  }

  private static String blankToNull(String s) {
    return s == null || s.isBlank() ? null : s.trim();
  }

  private static <T> Map<Long, T> byId(List<T> items, Function<T, Long> id) {
    return items.stream().collect(Collectors.toMap(id, Function.identity()));
  }
}
