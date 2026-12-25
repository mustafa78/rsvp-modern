package com.acme.rsvp.finance.expense;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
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

/**
 * A fund's treasurer reviews that fund's part of each receipt: corrects the split, approves, sends
 * back, or undoes an approval. Lines of other funds are left to their own treasurers, except when a
 * treasurer says the split between funds is wrong.
 *
 * <p>Every change loads the receipt through ReceiptRepository.findByIdForUpdate before reading any
 * line status, so a review and a shopper's fix never overwrite each other.
 */
@Service
@Transactional
public class ExpenseReviewService {

  static final String ENTITY = "EXPENSE";
  private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.US);
  private static final String NOTHING_WAITING = "Nothing in this fund is waiting for review.";

  private final FinanceAccess access;
  private final FinanceAuditService audit;
  private final ReceiptRepository receipts;
  private final ExpenseLineRepository lines;
  private final FinanceYearRepository years;
  private final ReceiptService receiptService;
  private final FinanceDepartmentRepository departments;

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
    lines.deleteAll(waiting);
    lines.flush();
    receiptService.addLines(r, r.getSubmittedBy(), parts);
    return finish(d, r, "RESPLIT", before, actor);
  }

  /**
   * This fund's waiting lines become APPROVED, or SETTLED when nothing is to be repaid, and count in
   * the fund's year. Nothing waiting: nothing changes.
   */
  public ReviewReceiptDto approve(Person actor, String dept, Long id, ApproveRequest req) {
    FinanceDepartment d = access.require(actor, dept, Capability.EXPENSE_REVIEW);
    Loaded x = load(d, id);
    Receipt r = x.receipt();
    List<ExpenseLine> waiting = fundLines(d, x.lines(), Set.of(Status.WAITING));
    if (waiting.isEmpty()) return review(d, receiptService.toDto(r));

    boolean useOpenYear = req != null && req.useOpenYear();
    ReceiptDto before = receiptService.toDto(r);
    Status to = r.isNoRepayment() || r.isFundPaid() ? Status.SETTLED : Status.APPROVED;
    // Every line's year first, so a refusal leaves no line half changed.
    List<Long> yearIds = waiting.stream().map(l -> yearFor(d, l.getExpenseDate(), useOpenYear).getId()).toList();
    OffsetDateTime now = OffsetDateTime.now();
    for (int i = 0; i < waiting.size(); i++) {
      ExpenseLine l = waiting.get(i);
      l.setStatus(to);
      l.setYearId(yearIds.get(i));
      l.setSentBackReason(null);
      l.setReviewedBy(actor.getId());
      l.setReviewedAt(now);
      l.setUpdatedAt(now);
    }
    lines.saveAll(waiting);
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

    String reason = req.reason().trim();
    ReceiptDto before = receiptService.toDto(r);
    OffsetDateTime now = OffsetDateTime.now();
    List<ExpenseLine> changed = req.wrongShare()
        ? x.lines().stream().filter(l -> l.getStatus() != Status.PAID).toList()
        : waiting;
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
   * Undoes this fund's approval: its APPROVED and SETTLED lines wait again and no longer count in a
   * year. Paid lines stay paid. A receipt paid from the fund cannot be reopened.
   */
  public ReviewReceiptDto reopen(Person actor, String dept, Long id) {
    FinanceDepartment d = access.require(actor, dept, Capability.EXPENSE_REVIEW);
    Loaded x = load(d, id);
    Receipt r = x.receipt();
    if (r.isFundPaid()) {
      throw new ConflictException("This receipt was paid from the fund, so its approval cannot be undone.");
    }
    List<ExpenseLine> approved = fundLines(d, x.lines(), Set.of(Status.APPROVED, Status.SETTLED));
    if (approved.isEmpty()) return review(d, receiptService.toDto(r));

    ReceiptDto before = receiptService.toDto(r);
    OffsetDateTime now = OffsetDateTime.now();
    for (ExpenseLine l : approved) {
      l.setStatus(Status.WAITING);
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
   * The year an expense dated `date` counts in: the fund's open year whose range contains the date,
   * or with `useOpenYear` the open year that starts latest. Refused when the fund has no open year.
   */
  @Transactional(readOnly = true)
  public FinanceYear yearFor(FinanceDepartment d, LocalDate date, boolean useOpenYear) {
    List<FinanceYear> open = years.findByDepartmentIdAndStatusOrderByStartsOnDesc(d.getId(), FinanceYear.Status.OPEN);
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
