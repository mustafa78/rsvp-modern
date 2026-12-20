package com.acme.rsvp.finance;

import static com.acme.rsvp.finance.FinanceService.auditView;
import static com.acme.rsvp.finance.FinanceService.blankToNull;
import static com.acme.rsvp.finance.FinanceService.displayName;
import static com.acme.rsvp.finance.FinanceService.money;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.acme.rsvp.exception.ConflictException;
import com.acme.rsvp.exception.NotFoundException;
import com.acme.rsvp.finance.FinanceAccess.Capability;
import com.acme.rsvp.finance.FinanceDtos.CheckDto;
import com.acme.rsvp.finance.FinanceDtos.CheckLine;
import com.acme.rsvp.finance.FinanceDtos.ChecksDue;
import com.acme.rsvp.finance.FinanceDtos.DepositChecksRequest;
import com.acme.rsvp.finance.FinanceDtos.SaveChecksRequest;
import com.acme.rsvp.finance.FinancePayment.Kind;
import com.acme.rsvp.finance.FinancePostDatedCheck.Status;
import com.acme.rsvp.model.Person;
import com.acme.rsvp.repository.PersonRepository;

/**
 * Post-dated checks. A held check is not money received; marking it deposited creates the payment.
 * As in FinanceService, every public method starts by asking FinanceAccess.
 */
@Service
@Transactional
public class FinanceCheckService {

  static final int MOST_AT_ONCE = 24;
  static final String RETURNED = "Check returned by the bank";
  static final String DEPOSITED_BY_MISTAKE = "Marked as deposited by mistake";
  private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.US);

  private final FinanceAccess access;
  private final FinanceAuditService audit;
  private final FinanceService finance;
  private final FinancePostDatedCheckRepository checks;
  private final FinancePaymentRepository payments;
  private final FinanceContributionRepository contributions;
  private final FinanceContributionTypeRepository types;
  private final FinanceYearRepository years;
  private final PersonRepository persons;

  public FinanceCheckService(FinanceAccess access, FinanceAuditService audit, FinanceService finance,
      FinancePostDatedCheckRepository checks, FinancePaymentRepository payments,
      FinanceContributionRepository contributions, FinanceContributionTypeRepository types,
      FinanceYearRepository years, PersonRepository persons) {
    this.access = access;
    this.audit = audit;
    this.finance = finance;
    this.checks = checks;
    this.payments = payments;
    this.contributions = contributions;
    this.types = types;
    this.years = years;
    this.persons = persons;
  }

  /* ---------------------------------------------------------------- reading */

  @Transactional(readOnly = true)
  public List<CheckDto> list(Person actor, String dept, Long yearId) {
    FinanceDepartment d = access.require(actor, dept, Capability.READ);
    FinanceYear y = finance.year(d, yearId);
    return view(checks.findByYearIdOrderByCheckDateAscIdAsc(y.getId()));
  }

  /** One family's checks for a year. The caller has already checked access. */
  @Transactional(readOnly = true)
  List<CheckDto> forFamily(Long yearId, Long personId) {
    return view(checks.findByYearIdAndPersonIdOrderByCheckDateAscIdAsc(yearId, personId));
  }

  /**
   * How many held checks have reached their date, over the department's open years. on is today
   * where the treasurer is, because the server's clock can be several hours ahead.
   */
  @Transactional(readOnly = true)
  public ChecksDue due(Person actor, String dept, LocalDate on) {
    FinanceDepartment d = access.require(actor, dept, Capability.READ);
    LocalDate day = on == null ? LocalDate.now() : on;
    List<Long> open = years.findByDepartmentIdOrderByStartsOnDesc(d.getId()).stream()
        .filter(y -> y.getStatus() == FinanceYear.Status.OPEN).map(FinanceYear::getId).toList();
    if (open.isEmpty()) return new ChecksDue(0, money(BigDecimal.ZERO));
    List<FinancePostDatedCheck> ready = checks.findByYearIdInAndStatus(open, Status.HELD).stream()
        .filter(c -> !c.getCheckDate().isAfter(day)).toList();
    return new ChecksDue(ready.size(),
        money(ready.stream().map(FinancePostDatedCheck::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add)));
  }

  /* ---------------------------------------------------------------- recording */

  /** Records the checks a family has handed over, all for the same thing. All are saved, or none. */
  public List<CheckDto> record(Person actor, String dept, Long yearId, SaveChecksRequest req) {
    FinanceDepartment d = access.require(actor, dept, Capability.COLLECT);
    FinanceYear y = finance.openYear(d, yearId);
    if (!persons.existsById(req.personId())) throw new NotFoundException("Family not found");
    if (req.checks().size() > MOST_AT_ONCE) {
      throw new IllegalArgumentException("Add at most " + MOST_AT_ONCE + " checks at a time.");
    }
    Kind kind = kind(req.kind());
    Long contributionId = null;
    if (kind == Kind.OTHER) {
      if (req.contributionId() == null) throw new IllegalArgumentException("Choose which entry these checks are for.");
      FinanceContribution c = contributions.findById(req.contributionId())
          .filter(found -> found.getYearId().equals(y.getId()) && req.personId().equals(found.getPersonId()))
          .orElseThrow(() -> new NotFoundException("Contribution not found"));
      contributionId = c.getId();
    } else if (req.contributionId() != null) {
      throw new IllegalArgumentException("Only an other contribution names an entry.");
    }

    // A check number already held or deposited for this family is almost certainly typed twice.
    Set<String> numbers = new HashSet<>();
    for (FinancePostDatedCheck old : checks.findByYearIdAndPersonIdOrderByCheckDateAscIdAsc(y.getId(), req.personId())) {
      if (old.getCheckNumber() != null && (old.isHeld() || old.getStatus() == Status.DEPOSITED)) {
        numbers.add(old.getCheckNumber().toLowerCase(Locale.ROOT));
      }
    }
    List<FinancePostDatedCheck> fresh = new ArrayList<>();
    for (CheckLine line : req.checks()) {
      String number = blankToNull(line.checkNumber());
      if (number != null && !numbers.add(number.toLowerCase(Locale.ROOT))) {
        throw new ConflictException("Check number " + number + " is already recorded for this family.");
      }
      FinancePostDatedCheck c = new FinancePostDatedCheck();
      c.setYearId(y.getId());
      c.setPersonId(req.personId());
      c.setKind(kind);
      c.setContributionId(contributionId);
      c.setCheckDate(line.checkDate());
      c.setCheckNumber(number);
      c.setAmount(money(line.amount()));
      c.setNote(blankToNull(req.note()));
      c.setRecordedBy(actor.getId());
      fresh.add(c);
    }
    for (FinancePostDatedCheck c : fresh) {
      checks.save(c);
      audit.record(d, "CHECK", c.getId(), "CREATE", null, checkAudit(c), actor);
    }
    return view(fresh);
  }

  /* ---------------------------------------------------------------- depositing */

  /**
   * Marks checks as deposited and records the payment for each. Every check is looked at before
   * any is changed, so a bank run is never left half entered.
   */
  public List<CheckDto> deposit(Person actor, String dept, DepositChecksRequest req) {
    FinanceDepartment d = access.require(actor, dept, Capability.COLLECT);
    LocalDate on = req.depositedOn() == null ? LocalDate.now() : req.depositedOn();
    // A day's grace, because the server's clock may be a few hours ahead of the treasurer's.
    if (on.isAfter(LocalDate.now().plusDays(1))) {
      throw new IllegalArgumentException("The deposit date cannot be in the future.");
    }
    List<FinancePostDatedCheck> chosen = new ArrayList<>();
    for (Long id : new java.util.LinkedHashSet<>(req.ids())) {
      FinancePostDatedCheck c = check(d, id);
      if (!c.isHeld()) throw new ConflictException(describe(c) + " is no longer waiting to be deposited.");
      if (c.getCheckDate().isAfter(on)) {
        throw new ConflictException(describe(c) + " is dated " + DAY.format(c.getCheckDate())
            + " and cannot be deposited before then.");
      }
      chosen.add(c);
    }
    for (FinancePostDatedCheck c : chosen) {
      Object before = checkAudit(c);
      FinancePayment p = new FinancePayment();
      p.setYearId(c.getYearId());
      p.setPersonId(c.getPersonId());
      p.setKind(c.getKind());
      p.setContributionId(c.getContributionId());
      p.setPaidOn(on);
      p.setMethod(FinancePayment.Method.CHECK);
      p.setReference(c.getCheckNumber());
      p.setAmount(c.getAmount());
      p.setNote(c.getNote());
      p.setRecordedBy(actor.getId());
      payments.save(p);
      audit.record(d, "PAYMENT", p.getId(), "CREATE", null, auditView(p), actor);
      c.setStatus(Status.DEPOSITED);
      c.setPaymentId(p.getId());
      c.setDepositedOn(on);
      audit.record(d, "CHECK", c.getId(), "DEPOSIT", before, checkAudit(c), actor);
    }
    return view(chosen);
  }

  /** The bank sent the check back. The payment is voided, so the balance is due again. */
  public CheckDto returned(Person actor, String dept, Long checkId, String reason) {
    FinanceDepartment d = access.require(actor, dept, Capability.COLLECT);
    FinancePostDatedCheck c = check(d, checkId);
    if (c.getStatus() != Status.DEPOSITED) throw new ConflictException("Only a deposited check can be marked as returned.");
    Object before = checkAudit(c);
    String why = blankToNull(reason) == null ? RETURNED : RETURNED + ". " + reason.trim();
    voidPayment(d, c, cut(why), actor);
    c.setStatus(Status.RETURNED);
    close(c, why, actor);
    audit.record(d, "CHECK", c.getId(), "RETURN", before, checkAudit(c), actor);
    return view(List.of(c)).get(0);
  }

  /** Undoes "deposited" when it was pressed for the wrong check. The check is held again. */
  public CheckDto reopen(Person actor, String dept, Long checkId) {
    FinanceDepartment d = access.require(actor, dept, Capability.COLLECT);
    FinancePostDatedCheck c = check(d, checkId);
    if (c.getStatus() != Status.DEPOSITED) throw new ConflictException("Only a deposited check can be put back.");
    Object before = checkAudit(c);
    voidPayment(d, c, DEPOSITED_BY_MISTAKE, actor);
    c.setStatus(Status.HELD);
    c.setPaymentId(null);
    c.setDepositedOn(null);
    audit.record(d, "CHECK", c.getId(), "REOPEN", before, checkAudit(c), actor);
    return view(List.of(c)).get(0);
  }

  /** The check was handed back or replaced before it was deposited. */
  public CheckDto cancel(Person actor, String dept, Long checkId, String reason) {
    FinanceDepartment d = access.require(actor, dept, Capability.COLLECT);
    FinancePostDatedCheck c = check(d, checkId);
    if (!c.isHeld()) throw new ConflictException("Only a check that is still held can be cancelled.");
    Object before = checkAudit(c);
    c.setStatus(Status.CANCELLED);
    close(c, reason.trim(), actor);
    audit.record(d, "CHECK", c.getId(), "CANCEL", before, checkAudit(c), actor);
    return view(List.of(c)).get(0);
  }

  /* ---------------------------------------------------------------- helpers */

  /** The check, in an open year of this department. */
  private FinancePostDatedCheck check(FinanceDepartment d, Long id) {
    FinancePostDatedCheck c = checks.findById(id).orElseThrow(() -> new NotFoundException("Check not found"));
    finance.openYear(d, c.getYearId());
    return c;
  }

  private void voidPayment(FinanceDepartment d, FinancePostDatedCheck c, String reason, Person actor) {
    FinancePayment p = payments.findById(c.getPaymentId()).orElseThrow(() -> new NotFoundException("Payment not found"));
    if (p.isVoided()) return;
    Object before = auditView(p);
    p.setVoidedAt(OffsetDateTime.now());
    p.setVoidedBy(actor.getId());
    p.setVoidReason(reason);
    audit.record(d, "PAYMENT", p.getId(), "VOID", before, auditView(p), actor);
  }

  private static void close(FinancePostDatedCheck c, String reason, Person actor) {
    c.setClosedAt(OffsetDateTime.now());
    c.setClosedBy(actor.getId());
    c.setCloseReason(cut(reason));
  }

  private static String cut(String s) {
    return s.length() > 255 ? s.substring(0, 255) : s;
  }

  private static String describe(FinancePostDatedCheck c) {
    return c.getCheckNumber() == null ? "The check dated " + DAY.format(c.getCheckDate()) : "Check " + c.getCheckNumber();
  }

  private static Kind kind(String raw) {
    try {
      return Kind.valueOf(raw.trim().toUpperCase());
    } catch (IllegalArgumentException e) {
      throw new IllegalArgumentException("Unknown kind of payment: " + raw);
    }
  }

  private List<CheckDto> view(List<FinancePostDatedCheck> list) {
    List<Long> ids = new ArrayList<>();
    for (FinancePostDatedCheck c : list) {
      ids.add(c.getPersonId());
      if (c.getRecordedBy() != null) ids.add(c.getRecordedBy());
    }
    Map<Long, Person> people = new HashMap<>();
    persons.findAllById(ids.stream().distinct().toList()).forEach(p -> people.put(p.getId(), p));
    Map<Long, String> typeNames = new HashMap<>();
    types.findAll().forEach(t -> typeNames.put(t.getId(), t.getName()));
    Map<Long, String> contributionNames = new HashMap<>();
    contributions.findAllById(list.stream().map(FinancePostDatedCheck::getContributionId).filter(id -> id != null).distinct().toList())
        .forEach(c -> contributionNames.put(c.getId(), typeNames.get(c.getTypeId())));
    List<CheckDto> out = new ArrayList<>();
    for (FinancePostDatedCheck c : list) {
      Person family = people.get(c.getPersonId());
      Person by = people.get(c.getRecordedBy());
      out.add(new CheckDto(c.getId(), c.getPersonId(), family.getItsNumber(), displayName(family), c.getKind().name(),
          c.getContributionId(), contributionNames.get(c.getContributionId()), c.getCheckDate(), c.getCheckNumber(),
          c.getAmount(), c.getNote(), c.getStatus().name(), c.getDepositedOn(), c.getCloseReason(),
          by == null ? null : by.getFirstName() + " " + by.getLastName(), c.getCreatedAt()));
    }
    return out;
  }

  private static Map<String, Object> checkAudit(FinancePostDatedCheck c) {
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("personId", c.getPersonId());
    m.put("kind", c.getKind().name());
    m.put("contributionId", c.getContributionId());
    m.put("checkDate", String.valueOf(c.getCheckDate()));
    m.put("checkNumber", c.getCheckNumber());
    m.put("amount", c.getAmount());
    m.put("status", c.getStatus().name());
    m.put("paymentId", c.getPaymentId());
    m.put("closeReason", c.getCloseReason());
    return m;
  }
}
