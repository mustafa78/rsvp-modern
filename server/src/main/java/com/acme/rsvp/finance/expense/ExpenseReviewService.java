package com.acme.rsvp.finance.expense;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.acme.rsvp.exception.ConflictException;
import com.acme.rsvp.exception.NotFoundException;
import com.acme.rsvp.finance.FinanceAccess;
import com.acme.rsvp.finance.FinanceAccess.Capability;
import com.acme.rsvp.finance.FinanceAuditService;
import com.acme.rsvp.finance.FinanceDepartment;
import com.acme.rsvp.finance.FinanceDepartmentRepository;
import com.acme.rsvp.finance.FinanceYear;
import com.acme.rsvp.finance.FinanceYearRepository;
import com.acme.rsvp.finance.expense.ExpenseDtos.ApproveRequest;
import com.acme.rsvp.finance.expense.ExpenseDtos.LineDto;
import com.acme.rsvp.finance.expense.ExpenseDtos.ReceiptDto;
import com.acme.rsvp.finance.expense.ExpenseDtos.ResplitRequest;
import com.acme.rsvp.finance.expense.ExpenseDtos.ReviewReceiptDto;
import com.acme.rsvp.finance.expense.ExpenseDtos.SendBackRequest;
import com.acme.rsvp.finance.expense.ExpenseLine.Status;
import com.acme.rsvp.model.Person;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;

/**
 * A fund's treasurer reviews that fund's part of each receipt: corrects the split, approves, sends
 * back, or undoes an approval. Lines of other funds are left to their own treasurers, except when a
 * treasurer says the split between funds is wrong.
 *
 * <p>Every change loads the receipt through ReceiptRepository.findByIdForUpdate before reading any
 * line status, so a review and a shopper's fix never overwrite each other. A change that sets or
 * clears a line's year then locks the lines it changes and, last, the years involved: receipt, then
 * lines, then years, the order paying and voiding use too, so no two of them wait on each other.
 */
@Service
@Transactional
public class ExpenseReviewService {

  static final String ENTITY = "EXPENSE";
  private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.US);
  private static final String NOTHING_WAITING = "Nothing in this fund is waiting for review.";
  static final String CHANGED = "This receipt changed. Review it again.";

  private final FinanceAccess access;
  private final FinanceAuditService audit;
  private final ReceiptRepository receipts;
  private final ExpenseLineRepository lines;
  private final FinanceYearRepository years;
  private final ReceiptService receiptService;
  private final FinanceDepartmentRepository departments;
  @PersistenceContext private EntityManager entityManager;

  public ExpenseReviewService(FinanceAccess access, FinanceAuditService audit, ReceiptRepository receipts,
      ExpenseLineRepository lines, FinanceYearRepository years, ReceiptService receiptService,
      FinanceDepartmentRepository departments) {
    this.departments = departments;
    this.access = access;
    this.audit = audit;
    this.receipts = receipts;
    this.lines = lines;
    this.years = years;
    this.receiptService = receiptService;
  }

  /** A receipt locked for this change, with all its lines. */
  private record Loaded(Receipt receipt, List<ExpenseLine> lines) {}

  /* ---------------------------------------------------------------- reading */

  /** Receipts with a line of this fund waiting for review, oldest first. */
  @Transactional(readOnly = true)
  public List<ReviewReceiptDto> queue(Person actor, String dept) {
    FinanceDepartment d = access.require(actor, dept, Capability.EXPENSE_READ);
    return receiptService.toDtos(receipts.findWithFundLineInStatus(d.getId(), Status.WAITING)).stream()
        .map(r -> review(d, r))
        .toList();
  }

  @Transactional(readOnly = true)
  public ReviewReceiptDto get(Person actor, String dept, Long id) {
    FinanceDepartment d = access.require(actor, dept, Capability.EXPENSE_READ);
    Receipt r = receipts.findById(id).orElseThrow(ExpenseReviewService::notFound);
    requireFundLine(d, lines.findByReceiptIdOrderByIdAsc(r.getId()));
    return review(d, receiptService.toDto(r));
  }

  /* ---------------------------------------------------------------- changing */

  /**
   * Replaces this fund's waiting lines with the treasurer's split. Every new part must be in this
   * fund, and together they must come to the share they replace.
   */
  public ReviewReceiptDto resplit(Person actor, String dept, Long id, ResplitRequest req) {
    FinanceDepartment d = access.require(actor, dept, Capability.EXPENSE_REVIEW);
    Loaded x = load(d, id);
    Receipt r = x.receipt();
    List<ExpenseLine> waiting = fundLines(d, x.lines(), Set.of(Status.WAITING));
    if (waiting.isEmpty()) throw new ConflictException(NOTHING_WAITING);

    List<ReceiptService.Part> parts = receiptService.parts(req.parts(), r.getPurchasedOn());
    if (parts.stream().anyMatch(p -> !Objects.equals(p.fund().getId(), d.getId()))) {
      throw new IllegalArgumentException("Every part must stay in " + d.getName() + ".");
    }
    ReceiptService.requireAddsUp(parts, sum(waiting));

    ReceiptDto before = receiptService.toDto(r);
    // The first time a treasurer changes the split, what the shopper claimed is kept beside it.
    if (r.getShopperClaim() == null && !r.isFundPaid() && !sameSplit(waiting, parts)) {
      r.setShopperClaim(receiptService.claimOf(before));
    }
    lines.deleteAll(waiting);
    lines.flush();
    receiptService.addLines(r, r.getSubmittedBy(), parts);
    return finish(d, r, "RESPLIT", before, actor);
  }

  /**
   * This fund's waiting lines become APPROVED, or SETTLED when nothing is to be repaid, and count in
   * the fund's year. Only when they are exactly the lines the treasurer was shown; otherwise, as when
   * nothing is waiting any more, the receipt changed and nothing does.
   */
  public ReviewReceiptDto approve(Person actor, String dept, Long id, ApproveRequest req) {
    FinanceDepartment d = access.require(actor, dept, Capability.EXPENSE_REVIEW);
    Loaded x = load(d, id);
    Receipt r = x.receipt();
    List<ExpenseLine> waiting = fundLines(d, x.lines(), Set.of(Status.WAITING));
    requireShown(waiting, req.lineIds());
    Map<Long, BigDecimal> approvedFor = approvedAmounts(waiting, req);
    String declineReason = req.declineReason() == null || req.declineReason().isBlank()
        ? null : req.declineReason().trim();
    if (!approvedFor.isEmpty() && declineReason == null) {
      throw new IllegalArgumentException("Say why part of it is not approved.");
    }
    lockLines(waiting);
    // The years last, locked, so none closes before this commits; a year closed meanwhile is not chosen.
    List<FinanceYear> open = lockOpenYears(d);

    ReceiptDto before = receiptService.toDto(r);
    Status to = r.isNoRepayment() || r.isFundPaid() ? Status.SETTLED : Status.APPROVED;
    // Every line's year first, so a refusal leaves no line half changed. A line approved for
    // nothing counts in no year, so it needs none.
    List<Long> yearIds = new ArrayList<>();
    for (ExpenseLine l : waiting) {
      boolean none = BigDecimal.ZERO.compareTo(approvedFor.getOrDefault(l.getId(), l.getAmount())) == 0;
      yearIds.add(none ? null : yearFor(open, d, l.getExpenseDate(), req.useOpenYear()).getId());
    }
    OffsetDateTime now = OffsetDateTime.now();
    List<ExpenseLine> declined = new ArrayList<>();
    for (int i = 0; i < waiting.size(); i++) {
      ExpenseLine l = waiting.get(i);
      BigDecimal approved = approvedFor.get(l.getId());
      l.setSentBackReason(null);
      l.setReviewedBy(actor.getId());
      l.setReviewedAt(now);
      l.setUpdatedAt(now);
      if (approved != null && approved.signum() == 0) {
        l.setStatus(Status.DECLINED);
        l.setDeclinedReason(declineReason);
        l.setYearId(null);
        continue;
      }
      if (approved != null) {
        // The part not approved becomes its own line, so the receipt still adds up to its total.
        declined.add(declinedPart(l, l.getAmount().subtract(approved), declineReason, actor, now));
        l.setAmount(approved);
      }
      l.setStatus(to);
      l.setYearId(yearIds.get(i));
    }
    lines.saveAll(waiting);
    lines.saveAll(declined);
    return finish(d, r, "APPROVE", before, actor);
  }

  /**
   * This fund's waiting lines go back to the shopper with the reason. When the split between funds
   * is wrong, every other line not yet paid goes back too and no longer counts in a year; each other
   * fund whose lines went back gets its own audit row. A receipt paid from the fund has no shopper
   * to send it to, so, as with reopen, it is refused.
   */
  public ReviewReceiptDto sendBack(Person actor, String dept, Long id, SendBackRequest req) {
    FinanceDepartment d = access.require(actor, dept, Capability.EXPENSE_REVIEW);
    Loaded x = load(d, id);
    Receipt r = x.receipt();
    if (r.isFundPaid()) {
      throw new ConflictException("This receipt was paid from the fund, so it cannot be sent back.");
    }
    List<ExpenseLine> waiting = fundLines(d, x.lines(), Set.of(Status.WAITING));
    if (waiting.isEmpty()) throw new ConflictException(NOTHING_WAITING);
    requireShown(waiting, req.lineIds());

    List<ExpenseLine> changed = req.wrongShare()
        ? x.lines().stream().filter(l -> l.getStatus() != Status.PAID && l.getStatus() != Status.DECLINED).toList()
        : waiting;
    lockLines(changed);
    // A wrong share also takes back other funds' approved parts; a closed year keeps its own.
    requireOpenYears(changed, "This expense counts in a closed year, so it cannot be sent back.");

    String reason = req.reason().trim();
    ReceiptDto before = receiptService.toDto(r);
    OffsetDateTime now = OffsetDateTime.now();
    for (ExpenseLine l : changed) {
      l.setStatus(Status.SENT_BACK);
      l.setSentBackReason(reason);
      l.setYearId(null);
      l.setReviewedBy(actor.getId());
      l.setReviewedAt(now);
      l.setUpdatedAt(now);
    }
    lines.saveAll(changed);
    ReviewReceiptDto out = finish(d, r, "SEND_BACK", before, actor);
    Set<Long> otherFunds = changed.stream().map(ExpenseLine::getDepartmentId)
        .filter(fundId -> !Objects.equals(fundId, d.getId())).collect(Collectors.toSet());
    for (FinanceDepartment other : departments.findAllById(otherFunds)) {
      audit.record(other, ENTITY, r.getId(), "SEND_BACK", before, out.receipt(), actor);
    }
    return out;
  }

  /**
   * Undoes this fund's approval: its APPROVED, SETTLED and DECLINED lines wait again and no longer
   * count in a year. Paid lines stay paid. A receipt paid from the fund cannot be reopened, nor a line in a
   * closed year.
   */
  public ReviewReceiptDto reopen(Person actor, String dept, Long id) {
    FinanceDepartment d = access.require(actor, dept, Capability.EXPENSE_REVIEW);
    Loaded x = load(d, id);
    Receipt r = x.receipt();
    if (r.isFundPaid()) {
      throw new ConflictException("This receipt was paid from the fund, so its approval cannot be undone.");
    }
    List<ExpenseLine> approved = fundLines(d, x.lines(), Set.of(Status.APPROVED, Status.SETTLED, Status.DECLINED));
    if (approved.isEmpty()) return review(d, receiptService.toDto(r));
    lockLines(approved);
    requireOpenYears(approved, "This expense counts in a closed year, so its approval cannot be undone.");

    ReceiptDto before = receiptService.toDto(r);
    OffsetDateTime now = OffsetDateTime.now();
    for (ExpenseLine l : approved) {
      l.setStatus(Status.WAITING);
      l.setDeclinedReason(null);
      l.setYearId(null);
      l.setReviewedBy(null);
      l.setReviewedAt(null);
      l.setUpdatedAt(now);
    }
    lines.saveAll(approved);
    return finish(d, r, "REOPEN", before, actor);
  }

  /* ---------------------------------------------------------------- years */

  /**
   * Locks every year of the fund until the transaction ends and returns the open ones, latest start
   * first. Each is re-read under the lock, so a year this transaction had already loaded before a
   * close committed is seen closed.
   */
  List<FinanceYear> lockOpenYears(FinanceDepartment d) {
    List<FinanceYear> all = years.findByDepartmentIdForUpdate(d.getId());
    all.forEach(entityManager::refresh);
    return all.stream()
        .filter(y -> y.getStatus() == FinanceYear.Status.OPEN)
        .sorted(Comparator.comparing(FinanceYear::getStartsOn).reversed())
        .toList();
  }

  /**
   * The years of these lines, locked until the transaction ends and re-read under the lock; each
   * must be OPEN, or `message` is the refusal. Lines with no year need none.
   */
  void requireOpenYears(Collection<ExpenseLine> ls, String message) {
    Set<Long> yearIds = ls.stream().map(ExpenseLine::getYearId).filter(Objects::nonNull).collect(Collectors.toSet());
    if (yearIds.isEmpty()) return;
    List<FinanceYear> locked = years.findByIdInForUpdate(yearIds);
    locked.forEach(entityManager::refresh);
    if (locked.stream().anyMatch(y -> y.getStatus() != FinanceYear.Status.OPEN)) {
      throw new ConflictException(message);
    }
  }

  /**
   * The year an expense dated `date` counts in, among the fund's `open` years (latest start first,
   * from lockOpenYears): the one whose range contains the date, or with `useOpenYear` the one that
   * starts latest. Refused when the fund has no open year.
   */
  static FinanceYear yearFor(List<FinanceYear> open, FinanceDepartment d, LocalDate date, boolean useOpenYear) {
    if (open.isEmpty()) {
      throw new ConflictException("This fund has no open year. Ask the Super Admin to open one.");
    }
    if (useOpenYear) return open.get(0);
    return open.stream()
        .filter(y -> !date.isBefore(y.getStartsOn()) && !date.isAfter(y.getEndsOn()))
        .findFirst()
        .orElseThrow(() -> new ConflictException("No open " + d.getName() + " year covers " + DAY.format(date)
            + ". You can count it in the current open year instead."));
  }

  /* ---------------------------------------------------------------- helpers */

  /** The receipt, locked until the transaction ends. A receipt with no line in this fund is "not found". */
  private Loaded load(FinanceDepartment d, Long id) {
    Receipt r = receipts.findByIdForUpdate(id).orElseThrow(ExpenseReviewService::notFound);
    List<ExpenseLine> all = lines.findByReceiptIdOrderByIdAsc(r.getId());
    requireFundLine(d, all);
    return new Loaded(r, all);
  }

  /**
   * The lines the treasurer was shown must be exactly the fund's waiting lines now; otherwise the
   * shopper, or another review, changed the receipt in the meantime.
   */
  private static void requireShown(List<ExpenseLine> waiting, List<Long> shown) {
    Set<Long> now = waiting.stream().map(ExpenseLine::getId).collect(Collectors.toSet());
    if (waiting.isEmpty() || !now.equals(new HashSet<>(shown))) throw new ConflictException(CHANGED);
  }

  /**
   * What the treasurer approves of each line they are reducing, by line id. A line approved in
   * full is not in the map. Each amount is from zero up to, never above, what was claimed.
   */
  private static Map<Long, BigDecimal> approvedAmounts(List<ExpenseLine> waiting, ApproveRequest req) {
    Map<Long, BigDecimal> out = new HashMap<>();
    if (req.adjustments() == null) return out;
    Map<Long, ExpenseLine> byId = waiting.stream().collect(Collectors.toMap(ExpenseLine::getId, l -> l));
    for (ExpenseDtos.Adjustment a : req.adjustments()) {
      ExpenseLine l = byId.get(a.lineId());
      if (l == null) throw new ConflictException(CHANGED);
      BigDecimal amount = a.approvedAmount();
      if (amount.signum() < 0 || amount.stripTrailingZeros().scale() > 2) {
        throw new IllegalArgumentException("An approved amount is zero or more, with at most two decimal places.");
      }
      if (amount.compareTo(l.getAmount()) > 0) {
        throw new IllegalArgumentException("You cannot approve more than was claimed.");
      }
      if (amount.compareTo(l.getAmount()) < 0) out.put(l.getId(), amount.setScale(2));
    }
    return out;
  }

  /** A DECLINED line for the part of `from` that is not approved. */
  private static ExpenseLine declinedPart(ExpenseLine from, BigDecimal amount, String reason, Person actor,
      OffsetDateTime now) {
    ExpenseLine l = new ExpenseLine();
    l.setDepartmentId(from.getDepartmentId());
    l.setReceiptId(from.getReceiptId());
    l.setSource(from.getSource());
    l.setEventId(from.getEventId());
    l.setCategoryId(from.getCategoryId());
    l.setDescription(from.getDescription());
    l.setAmount(amount);
    l.setStatus(Status.DECLINED);
    l.setDeclinedReason(reason);
    l.setPayeePersonId(from.getPayeePersonId());
    l.setExpenseDate(from.getExpenseDate());
    l.setReviewedBy(actor.getId());
    l.setReviewedAt(now);
    l.setUpdatedAt(now);
    return l;
  }

  /** Whether the treasurer's parts are the waiting lines as they stand: same things, same amounts. */
  private static boolean sameSplit(List<ExpenseLine> waiting, List<ReceiptService.Part> parts) {
    List<String> now = waiting.stream()
        .map(l -> l.getEventId() + "|" + l.getCategoryId() + "|" + l.getDescription() + "|" + l.getAmount().setScale(2))
        .sorted().toList();
    List<String> next = parts.stream()
        .map(p -> p.eventId() + "|" + p.category().getId() + "|" + p.description() + "|" + p.amount().setScale(2))
        .sorted().toList();
    return now.equals(next);
  }

  /** Locks the lines (in id order) after their receipt and before any year. */
  private void lockLines(List<ExpenseLine> ls) {
    if (!ls.isEmpty()) lines.findByIdInForUpdate(ls.stream().map(ExpenseLine::getId).toList());
  }

  private static void requireFundLine(FinanceDepartment d, List<ExpenseLine> all) {
    if (all.stream().noneMatch(l -> Objects.equals(l.getDepartmentId(), d.getId()))) throw notFound();
  }

  /** Writes the change, records one audit row for the receipt, and returns the fund's view of it. */
  private ReviewReceiptDto finish(FinanceDepartment d, Receipt r, String action, ReceiptDto before, Person actor) {
    r.setUpdatedAt(OffsetDateTime.now());
    receipts.save(r);
    lines.flush();
    ReceiptDto after = receiptService.toDto(r);
    audit.record(d, ENTITY, r.getId(), action, before, after, actor);
    return review(d, after);
  }

  private static ReviewReceiptDto review(FinanceDepartment d, ReceiptDto r) {
    BigDecimal share = r.lines().stream().filter(l -> d.getCode().equals(l.fundCode()))
        .map(LineDto::amount).reduce(BigDecimal.ZERO.setScale(2), BigDecimal::add);
    boolean others = r.lines().stream().anyMatch(l -> !d.getCode().equals(l.fundCode()));
    return new ReviewReceiptDto(r, share, others);
  }

  private static List<ExpenseLine> fundLines(FinanceDepartment d, List<ExpenseLine> all, Set<Status> statuses) {
    return all.stream()
        .filter(l -> Objects.equals(l.getDepartmentId(), d.getId()) && statuses.contains(l.getStatus()))
        .toList();
  }

  private static BigDecimal sum(List<ExpenseLine> ls) {
    return ls.stream().map(ExpenseLine::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
  }

  private static NotFoundException notFound() {
    return new NotFoundException("Receipt not found");
  }
}
