package com.acme.rsvp.finance.expense;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import com.acme.rsvp.exception.ConflictException;
import com.acme.rsvp.exception.NotFoundException;
import com.acme.rsvp.finance.FinanceAccess;
import com.acme.rsvp.finance.FinanceAccess.Capability;
import com.acme.rsvp.finance.FinanceAuditService;
import com.acme.rsvp.finance.FinanceDepartment;
import com.acme.rsvp.finance.FinanceYear;
import com.acme.rsvp.finance.FinanceYearRepository;
import com.acme.rsvp.finance.expense.ExpenseDtos.CountsDto;
import com.acme.rsvp.finance.expense.ExpenseDtos.ExpenseRowDto;
import com.acme.rsvp.finance.expense.ExpenseDtos.FundPaidRequest;
import com.acme.rsvp.finance.expense.ExpenseDtos.PayeeDto;
import com.acme.rsvp.finance.expense.ExpenseDtos.PayoutDto;
import com.acme.rsvp.finance.expense.ExpenseDtos.PayoutRequest;
import com.acme.rsvp.finance.expense.ExpenseDtos.ReceiptDto;
import com.acme.rsvp.finance.expense.ExpenseDtos.VoidRequest;
import com.acme.rsvp.finance.expense.ExpenseLine.Status;
import com.acme.rsvp.model.Event;
import com.acme.rsvp.model.Person;
import com.acme.rsvp.repository.EventRepository;
import com.acme.rsvp.repository.PersonRepository;

/**
 * Paying people back, expenses the fund paid directly, and the fund's expense lists and counts.
 *
 * <p>A payout or a void spans several receipts. Each locks every receipt involved, in ascending id
 * order, before reading any line status, then locks the lines themselves; a void first locks the
 * payout. So two treasurers pressing "Pay" together never pay a line twice, and a payout is never
 * voided twice.
 */
@Service
@Transactional
public class PayoutService {

  static final String ENTITY = "PAYOUT";
  static final String CHANGED = "One of these has already been paid or changed. Refresh and try again.";

  /** What the audit trail keeps of a payout: ids, counts and the amount, never a name. */
  record PayoutAudit(Long payoutId, Long payeePersonId, LocalDate paidOn, String method, String reference,
      BigDecimal amount, List<Long> lineIds, int lineCount, boolean voided, String voidReason) {}

  /** What the audit trail keeps of an expense paid from the fund. */
  record FundPaidAudit(Long receiptId, LocalDate purchasedOn, BigDecimal total, List<Long> lineIds, int lineCount,
      int fileCount) {}

  private final FinanceAccess access;
  private final FinanceAuditService audit;
  private final ReceiptRepository receipts;
  private final ExpenseLineRepository lines;
  private final PayoutRepository payouts;
  private final FinanceYearRepository years;
  private final PersonRepository persons;
  private final EventRepository events;
  private final ExpenseCategoryRepository categories;
  private final ReceiptService receiptService;
  private final ExpenseReviewService review;

  public PayoutService(FinanceAccess access, FinanceAuditService audit, ReceiptRepository receipts,
      ExpenseLineRepository lines, PayoutRepository payouts, FinanceYearRepository years, PersonRepository persons,
      EventRepository events, ExpenseCategoryRepository categories, ReceiptService receiptService,
      ExpenseReviewService review) {
    this.access = access;
    this.audit = audit;
    this.receipts = receipts;
    this.lines = lines;
    this.payouts = payouts;
    this.years = years;
    this.persons = persons;
    this.events = events;
    this.categories = categories;
    this.receiptService = receiptService;
    this.review = review;
  }

  /* ---------------------------------------------------------------- reading */

  /** Approved lines grouped by the person owed them, largest total first. */
  @Transactional(readOnly = true)
  public List<PayeeDto> toPay(Person actor, String dept) {
    FinanceDepartment d = access.require(actor, dept, Capability.EXPENSE_READ);
    List<ExpenseLine> owed = lines.findByDepartmentIdAndStatusOrderByExpenseDateAscIdAsc(d.getId(), Status.APPROVED)
        .stream().filter(l -> l.getPayeePersonId() != null).toList();
    List<ExpenseRowDto> rows = rows(owed);
    Map<Long, Person> payees = byId(persons.findAllById(
        owed.stream().map(ExpenseLine::getPayeePersonId).collect(Collectors.toSet())), Person::getId);

    Map<Long, List<ExpenseRowDto>> byPayee = new LinkedHashMap<>();
    for (int i = 0; i < owed.size(); i++) {
      byPayee.computeIfAbsent(owed.get(i).getPayeePersonId(), k -> new ArrayList<>()).add(rows.get(i));
    }
    List<PayeeDto> out = new ArrayList<>();
    byPayee.forEach((personId, ls) -> out.add(new PayeeDto(personId, fullName(payees.get(personId)),
        sum(ls.stream().map(ExpenseRowDto::amount).toList()),
        (int) ls.stream().map(ExpenseRowDto::receiptId).filter(Objects::nonNull).distinct().count(),
        ls.stream().map(ExpenseRowDto::expenseDate).min(Comparator.naturalOrder()).orElse(null), ls)));
    out.sort(Comparator.comparing(PayeeDto::total).reversed()
        .thenComparing(PayeeDto::name, Comparator.nullsLast(Comparator.naturalOrder())));
    return out;
  }

  /** The fund's payouts, newest first, voided ones included. With a year: those paid within its dates. */
  @Transactional(readOnly = true)
  public List<PayoutDto> payouts(Person actor, String dept, Long yearId) {
    FinanceDepartment d = access.require(actor, dept, Capability.EXPENSE_READ);
    List<Payout> list;
    if (yearId == null) {
      list = payouts.findByDepartmentIdOrderByPaidOnDescIdDesc(d.getId());
    } else {
      FinanceYear y = years.findById(yearId)
          .filter(yr -> Objects.equals(yr.getDepartment().getId(), d.getId()))
          .orElseThrow(() -> new NotFoundException("Year not found"));
      list = payouts.findByDepartmentIdAndPaidOnBetweenOrderByPaidOnDescIdDesc(d.getId(), y.getStartsOn(),
          y.getEndsOn());
    }
    Map<Long, Person> payees = byId(persons.findAllById(
        list.stream().map(Payout::getPayeePersonId).collect(Collectors.toSet())), Person::getId);
    return list.stream().map(p -> toDto(p, payees.get(p.getPayeePersonId()))).toList();
  }

  /** One payout of the fund. */
  @Transactional(readOnly = true)
  public PayoutDto payout(Person actor, String dept, Long id) {
    FinanceDepartment d = access.require(actor, dept, Capability.EXPENSE_READ);
    Payout p = payouts.findById(id)
        .filter(x -> Objects.equals(x.getDepartmentId(), d.getId()))
        .orElseThrow(() -> new NotFoundException("Payout not found"));
    return toDto(p, persons.findById(p.getPayeePersonId()).orElse(null));
  }

  /**
   * The fund's expense lines, newest first. A year lists what counts in it and what is waiting or
   * sent back with a date inside it. Every filter is optional; `q` matches the shopper's name,
   * the store or the description, ignoring case.
   */
  @Transactional(readOnly = true)
  public List<ExpenseRowDto> list(Person actor, String dept, Long yearId, String status, Long categoryId, String q) {
    FinanceDepartment d = access.require(actor, dept, Capability.EXPENSE_READ);
    Status wanted = null;
    if (status != null && !status.isBlank()) {
      try {
        wanted = Status.valueOf(status.trim());
      } catch (IllegalArgumentException e) {
        throw new IllegalArgumentException("Choose a status from the list.");
      }
    }
    // Without a year the dates are not used; they only have to be dates.
    LocalDate yearStart = LocalDate.EPOCH;
    LocalDate yearEnd = LocalDate.EPOCH;
    if (yearId != null) {
      FinanceYear y = years.findById(yearId)
          .filter(yr -> Objects.equals(yr.getDepartment().getId(), d.getId()))
          .orElseThrow(() -> new NotFoundException("Year not found"));
      yearStart = y.getStartsOn();
      yearEnd = y.getEndsOn();
    }
    List<ExpenseRowDto> rows = rows(lines.search(d.getId(), yearId, yearStart, yearEnd, wanted, categoryId));
    String text = q == null || q.isBlank() ? null : q.trim().toLowerCase(Locale.ROOT);
    if (text == null) return rows;
    return rows.stream()
        .filter(r -> contains(r.shopperName(), text) || contains(r.storeName(), text)
            || contains(r.description(), text))
        .toList();
  }

  /** The badges: receipts waiting for this fund's review, and people this fund owes. */
  @Transactional(readOnly = true)
  public CountsDto counts(Person actor, String dept) {
    FinanceDepartment d = access.require(actor, dept, Capability.EXPENSE_READ);
    return new CountsDto(lines.countReceiptsInStatus(d.getId(), Status.WAITING),
        lines.countPayeesInStatus(d.getId(), Status.APPROVED));
  }

  /* ---------------------------------------------------------------- paying */

  /**
   * Pays one person for some of their approved lines in this fund. Every line must still be
   * APPROVED, in this fund, owed to this person and in an open year; otherwise nothing is paid.
   */
  public PayoutDto pay(Person actor, String dept, PayoutRequest req) {
    FinanceDepartment d = access.require(actor, dept, Capability.EXPENSE_REVIEW);
    Payout.Method method = method(req.method());
    // A day's grace, because the server's clock may be a few hours ahead of the treasurer's.
    if (req.paidOn().isAfter(LocalDate.now().plusDays(1))) {
      throw new IllegalArgumentException("The payment date cannot be in the future.");
    }
    if (req.lineIds().stream().anyMatch(Objects::isNull)) {
      throw new IllegalArgumentException("Choose the expenses to pay.");
    }
    Set<Long> ids = new HashSet<>(req.lineIds());

    lockReceipts(lines.findReceiptIdsOfLines(ids));
    List<ExpenseLine> paying = lines.findByIdInForUpdate(ids);
    boolean allPayable = paying.size() == ids.size() && paying.stream().allMatch(l ->
        l.getStatus() == Status.APPROVED
            && Objects.equals(l.getDepartmentId(), d.getId())
            && Objects.equals(l.getPayeePersonId(), req.payeePersonId())
            && l.getYearId() != null);
    if (!allPayable) throw new ConflictException(CHANGED);
    review.requireOpenYears(paying, "This expense counts in a closed year, so it cannot be paid.");

    Payout p = new Payout();
    p.setDepartmentId(d.getId());
    p.setPayeePersonId(req.payeePersonId());
    p.setPaidOn(req.paidOn());
    p.setMethod(method);
    p.setReference(blankToNull(req.reference()));
    p.setAmount(sum(paying.stream().map(ExpenseLine::getAmount).toList()));
    p.setRecordedBy(actor.getId());
    payouts.save(p);

    OffsetDateTime now = OffsetDateTime.now();
    for (ExpenseLine l : paying) {
      l.setStatus(Status.PAID);
      l.setPayoutId(p.getId());
      l.setUpdatedAt(now);
    }
    lines.saveAll(paying);
    lines.flush();
    audit.record(d, ENTITY, p.getId(), "CREATE", null, auditOf(p, paying), actor);
    return toDto(p, persons.findById(p.getPayeePersonId()).orElse(null));
  }

  /** Cancels a wrong payout: it stays in the history, marked void, and its lines are owed again. */
  public PayoutDto voidPayout(Person actor, String dept, Long id, VoidRequest req) {
    FinanceDepartment d = access.require(actor, dept, Capability.EXPENSE_REVIEW);
    Payout p = payouts.findByIdForUpdate(id)
        .filter(x -> Objects.equals(x.getDepartmentId(), d.getId()))
        .orElseThrow(() -> new NotFoundException("Payout not found"));
    if (p.isVoided()) throw new ConflictException("This payout has already been voided.");

    lockReceipts(lines.findReceiptIdsOfPayout(p.getId()));
    List<ExpenseLine> paid = lines.findByPayoutIdForUpdate(p.getId());
    if (paid.stream().anyMatch(l -> l.getStatus() != Status.PAID)) throw new ConflictException(CHANGED);
    review.requireOpenYears(paid, "This payout counts in a closed year, so it cannot be voided.");

    PayoutAudit before = auditOf(p, paid);
    OffsetDateTime now = OffsetDateTime.now();
    for (ExpenseLine l : paid) {
      l.setStatus(Status.APPROVED);
      l.setPayoutId(null);
      l.setUpdatedAt(now);
    }
    lines.saveAll(paid);
    p.setVoidedAt(now);
    p.setVoidedBy(actor.getId());
    p.setVoidReason(req.reason().trim());
    payouts.save(p);
    lines.flush();
    audit.record(d, ENTITY, p.getId(), "VOID", before, auditOf(p, paid), actor);
    return toDto(p, persons.findById(p.getPayeePersonId()).orElse(null));
  }

  /* ---------------------------------------------------------------- paid from the fund */

  /**
   * Records an expense the fund paid directly. Its parts must all be in this fund; its lines are
   * owed to nobody and are SETTLED at once in the year the approval rule picks. A file is optional.
   */
  public ReceiptDto fundPaid(Person actor, String dept, FundPaidRequest req, List<MultipartFile> files) {
    FinanceDepartment d = access.require(actor, dept, Capability.EXPENSE_REVIEW);
    if (req == null) throw new IllegalArgumentException("Fill in the expense details.");
    List<ReceiptService.Part> parts = receiptService.parts(req.parts(), req.purchasedOn());
    if (parts.stream().anyMatch(p -> !Objects.equals(p.fund().getId(), d.getId()))) {
      throw new IllegalArgumentException("Every part must be in " + d.getName() + ".");
    }
    // Every year first, so a refusal saves nothing. The years stay locked until this commits, so none
    // closes in between; the receipt and lines are new, so nobody else can hold their locks.
    List<FinanceYear> open = review.lockOpenYears(d);
    List<Long> yearIds = parts.stream()
        .map(p -> ExpenseReviewService.yearFor(open, d, p.expenseDate(), req.useOpenYear()).getId()).toList();

    Receipt r = receiptService.saveFundPaid(actor, req, parts, files);
    List<ExpenseLine> created = receiptService.addLines(r, null, parts);
    OffsetDateTime now = OffsetDateTime.now();
    for (int i = 0; i < created.size(); i++) {
      ExpenseLine l = created.get(i);
      l.setStatus(Status.SETTLED);
      l.setYearId(yearIds.get(i));
      l.setReviewedBy(actor.getId());
      l.setReviewedAt(now);
      l.setUpdatedAt(now);
    }
    lines.saveAll(created);
    lines.flush();
    ReceiptDto after = receiptService.toDto(r);
    audit.record(d, ReceiptService.ENTITY, r.getId(), "FUND_PAID", null,
        new FundPaidAudit(r.getId(), r.getPurchasedOn(), r.getTotal(),
            created.stream().map(ExpenseLine::getId).toList(), created.size(), after.files().size()),
        actor);
    return after;
  }

  /* ---------------------------------------------------------------- helpers */

  /** Locks the receipts in ascending id order, the order every multi-receipt change uses. */
  private void lockReceipts(Collection<Long> receiptIds) {
    receiptIds.stream().sorted().forEach(id -> receipts.findByIdForUpdate(id));
  }

  private static Payout.Method method(String raw) {
    try {
      return Payout.Method.valueOf(raw.trim());
    } catch (IllegalArgumentException e) {
      throw new IllegalArgumentException("Choose how it was paid: check, Zelle or cash.");
    }
  }

  /** Builds the rows for these lines, in their order, with one query per related table. */
  private List<ExpenseRowDto> rows(List<ExpenseLine> ls) {
    if (ls.isEmpty()) return List.of();
    Map<Long, Receipt> receiptsById = byId(receipts.findAllById(
        ls.stream().map(ExpenseLine::getReceiptId).filter(Objects::nonNull).collect(Collectors.toSet())),
        Receipt::getId);
    Map<Long, Person> people = byId(persons.findAllById(
        receiptsById.values().stream().map(Receipt::getSubmittedBy).collect(Collectors.toSet())), Person::getId);
    Map<Long, Event> eventsById = byId(events.findAllById(
        ls.stream().map(ExpenseLine::getEventId).filter(Objects::nonNull).collect(Collectors.toSet())),
        Event::getId);
    Map<Long, ExpenseCategory> cats = byId(categories.findAllById(
        ls.stream().map(ExpenseLine::getCategoryId).collect(Collectors.toSet())), ExpenseCategory::getId);
    Map<Long, FinanceYear> yearsById = byId(years.findAllById(
        ls.stream().map(ExpenseLine::getYearId).filter(Objects::nonNull).collect(Collectors.toSet())),
        FinanceYear::getId);
    Map<Long, Payout> paid = byId(payouts.findAllById(
        ls.stream().map(ExpenseLine::getPayoutId).filter(Objects::nonNull).collect(Collectors.toSet())),
        Payout::getId);

    List<ExpenseRowDto> out = new ArrayList<>(ls.size());
    for (ExpenseLine l : ls) {
      Receipt r = l.getReceiptId() == null ? null : receiptsById.get(l.getReceiptId());
      Event e = l.getEventId() == null ? null : eventsById.get(l.getEventId());
      ExpenseCategory c = cats.get(l.getCategoryId());
      FinanceYear y = l.getYearId() == null ? null : yearsById.get(l.getYearId());
      Payout p = l.getPayoutId() == null ? null : paid.get(l.getPayoutId());
      out.add(new ExpenseRowDto(l.getId(), l.getReceiptId(),
          r == null ? null : fullName(people.get(r.getSubmittedBy())),
          r == null ? null : r.getStoreName(), l.getExpenseDate(),
          e == null ? null : ReceiptService.eventLabel(e), c == null ? null : c.getName(), l.getDescription(),
          l.getAmount(), l.getStatus().name(), y == null ? null : y.getLabel(),
          l.getStatus() == Status.PAID && p != null ? p.getPaidOn() : null,
          r != null && r.isNoRepayment(), r != null && r.isFundPaid()));
    }
    return out;
  }

  static PayoutDto toDto(Payout p, Person payee) {
    return new PayoutDto(p.getId(), fullName(payee), p.getPaidOn(), p.getMethod().name(), p.getReference(),
        p.getAmount(), p.isVoided(), p.getVoidReason(),
        p.getRecordEmailedAt() == null ? null : p.getRecordEmailedAt().toInstant());
  }

  private static PayoutAudit auditOf(Payout p, List<ExpenseLine> ls) {
    return new PayoutAudit(p.getId(), p.getPayeePersonId(), p.getPaidOn(), p.getMethod().name(), p.getReference(),
        p.getAmount(), ls.stream().map(ExpenseLine::getId).toList(), ls.size(), p.isVoided(), p.getVoidReason());
  }

  private static String fullName(Person p) {
    return p == null ? null : p.getFirstName() + " " + p.getLastName();
  }

  private static boolean contains(String value, String text) {
    return value != null && value.toLowerCase(Locale.ROOT).contains(text);
  }

  private static BigDecimal sum(List<BigDecimal> amounts) {
    return amounts.stream().reduce(BigDecimal.ZERO.setScale(2), BigDecimal::add);
  }

  private static String blankToNull(String s) {
    return s == null || s.isBlank() ? null : s.trim();
  }

  private static <T> Map<Long, T> byId(List<T> items, Function<T, Long> id) {
    return items.stream().collect(Collectors.toMap(id, Function.identity()));
  }
}
