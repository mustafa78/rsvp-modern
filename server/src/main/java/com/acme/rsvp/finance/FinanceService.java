package com.acme.rsvp.finance;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.acme.rsvp.exception.ConflictException;
import com.acme.rsvp.exception.NotFoundException;
import com.acme.rsvp.finance.FinanceAccess.Capability;
import com.acme.rsvp.finance.FinanceDtos.AuditDto;
import com.acme.rsvp.finance.FinanceDtos.DepartmentDto;
import com.acme.rsvp.finance.FinanceDtos.FamiliesResponse;
import com.acme.rsvp.finance.FinanceDtos.FamilyRow;
import com.acme.rsvp.finance.FinanceDtos.ImportRequest;
import com.acme.rsvp.finance.FinanceDtos.ImportResult;
import com.acme.rsvp.finance.FinanceDtos.ImportRow;
import com.acme.rsvp.finance.FinanceDtos.PledgeDto;
import com.acme.rsvp.finance.FinanceDtos.SavePledgeRequest;
import com.acme.rsvp.finance.FinanceDtos.SaveYearRequest;
import com.acme.rsvp.finance.FinanceDtos.Totals;
import com.acme.rsvp.finance.FinanceDtos.YearDto;
import com.acme.rsvp.finance.FinancePledge.Kind;
import com.acme.rsvp.finance.expense.ExpenseLine;
import com.acme.rsvp.finance.expense.ExpenseLineRepository;
import com.acme.rsvp.model.Person;
import com.acme.rsvp.repository.PersonRepository;

/**
 * Years and pledges. Every public method starts by asking FinanceAccess, so nothing here can be
 * reached without the right role for the department.
 */
@Service
@Transactional
public class FinanceService {

  static final String IMPORT_REASON = "Imported from spreadsheet";
  static final String OPENING_NOTE = "Received before the app, from the spreadsheet";

  private final FinanceAccess access;
  private final FinanceAuditService audit;
  private final FinanceYearRepository years;
  private final FinancePledgeRepository pledges;
  private final FinanceAuditLogRepository auditLogs;
  private final FinancePaymentRepository payments;
  private final PersonRepository persons;
  private final FinancePostDatedCheckRepository checks;
  private final ExpenseLineRepository expenseLines;
  private final com.acme.rsvp.service.EmailService email;

  public FinanceService(FinanceAccess access, FinanceAuditService audit, FinanceYearRepository years,
      FinancePledgeRepository pledges, FinanceAuditLogRepository auditLogs, FinancePaymentRepository payments,
      PersonRepository persons, FinancePostDatedCheckRepository checks, ExpenseLineRepository expenseLines,
      com.acme.rsvp.service.EmailService email) {
    this.email = email;
    this.checks = checks;
    this.expenseLines = expenseLines;
    this.payments = payments;
    this.access = access;
    this.audit = audit;
    this.years = years;
    this.pledges = pledges;
    this.auditLogs = auditLogs;
    this.persons = persons;
  }

  /* ---------------------------------------------------------------- departments and years */

  @Transactional(readOnly = true)
  public List<DepartmentDto> departments(Person actor) {
    return access.departmentsFor(actor).stream()
        .map(d -> new DepartmentDto(d.getCode(), d.getName(),
            access.has(actor, d, Capability.PLEDGE), access.has(actor, d, Capability.COLLECT),
            access.has(actor, d, Capability.MANAGE),
            d.hasIncome(), access.has(actor, d, Capability.READ),
            access.has(actor, d, Capability.EXPENSE_REVIEW), access.has(actor, d, Capability.EXPENSE_CHARGE),
            access.has(actor, d, Capability.EXPENSE_SETUP), d.getRecordsEmail(), email.isEnabled()))
        .toList();
  }

  /** Sets where a copy of the fund's payment records is emailed. Blank clears it. */
  public DepartmentDto setRecordsEmail(Person actor, String dept, String address) {
    FinanceDepartment d = access.require(actor, dept, Capability.MANAGE);
    String before = d.getRecordsEmail();
    d.setRecordsEmail(address == null || address.isBlank() ? null : address.trim());
    audit.record(d, "DEPARTMENT", d.getId(), "RECORDS_EMAIL", java.util.Map.of("recordsEmail", before == null ? "" : before),
        java.util.Map.of("recordsEmail", d.getRecordsEmail() == null ? "" : d.getRecordsEmail()), actor);
    return departments(actor).stream().filter(x -> x.code().equals(d.getCode())).findFirst().orElseThrow();
  }

  /** The year list is shared setup, not income: anyone who sees the fund's expenses may read it. */
  @Transactional(readOnly = true)
  public List<YearDto> years(Person actor, String dept) {
    FinanceDepartment d = access.require(actor, dept, Capability.EXPENSE_READ);
    return years.findByDepartmentIdOrderByStartsOnDesc(d.getId()).stream().map(FinanceService::toDto).toList();
  }

  public YearDto createYear(Person actor, String dept, SaveYearRequest req) {
    FinanceDepartment d = access.require(actor, dept, Capability.MANAGE);
    if (years.existsByDepartmentIdAndLabel(d.getId(), req.label().trim())) {
      throw new IllegalArgumentException("A year called " + req.label().trim() + " already exists.");
    }
    FinanceYear y = new FinanceYear();
    y.setDepartment(d);
    apply(y, req);
    years.save(y);
    audit.record(d, "YEAR", y.getId(), "CREATE", null, toDto(y), actor);
    return toDto(y);
  }

  public YearDto updateYear(Person actor, String dept, Long yearId, SaveYearRequest req) {
    FinanceDepartment d = access.require(actor, dept, Capability.MANAGE);
    FinanceYear y = year(d, yearId);
    YearDto before = toDto(y);
    if (!y.getLabel().equals(req.label().trim())
        && years.existsByDepartmentIdAndLabel(d.getId(), req.label().trim())) {
      throw new IllegalArgumentException("A year called " + req.label().trim() + " already exists.");
    }
    apply(y, req);
    audit.record(d, "YEAR", y.getId(), "UPDATE", before, toDto(y), actor);
    return toDto(y);
  }

  public YearDto setYearStatus(Person actor, String dept, Long yearId, FinanceYear.Status status) {
    FinanceDepartment d = access.require(actor, dept, Capability.MANAGE);
    FinanceYear y = year(d, yearId);
    if (status == FinanceYear.Status.CLOSED) {
      // Locked, so a payout cannot be voided into this year while it closes.
      years.findByIdInForUpdate(List.of(y.getId()));
      long unpaid = expenseLines.countByYearIdAndStatus(y.getId(), ExpenseLine.Status.APPROVED);
      if (unpaid > 0) {
        throw new ConflictException(unpaid == 1 ? "1 approved expense in this year is not paid yet."
            : unpaid + " approved expenses in this year are not paid yet.");
      }
    }
    YearDto before = toDto(y);
    y.setStatus(status);
    audit.record(d, "YEAR", y.getId(), "UPDATE", before, toDto(y), actor);
    return toDto(y);
  }

  private void apply(FinanceYear y, SaveYearRequest req) {
    if (!req.endsOn().isAfter(req.startsOn())) {
      throw new IllegalArgumentException("The end date must be after the start date.");
    }
    y.setLabel(req.label().trim());
    y.setStartsOn(req.startsOn());
    y.setEndsOn(req.endsOn());
    y.setFirstUnitRate(money(req.firstUnitRate()));
    y.setMultiUnitRate(money(req.multiUnitRate()));
  }

  /* ---------------------------------------------------------------- the unit rule */

  /**
   * One unit costs the first-unit rate; two or more cost the multi-unit rate each. Returns null
   * when the rule does not apply (no units, a fraction, or less than one), which means the amount
   * has to be given with a reason.
   */
  static BigDecimal calculate(FinanceYear y, BigDecimal units) {
    if (units == null || units.compareTo(BigDecimal.ONE) < 0) return null;
    if (units.stripTrailingZeros().scale() > 0) return null;
    if (units.compareTo(BigDecimal.ONE) == 0) return money(y.getFirstUnitRate());
    return money(y.getMultiUnitRate().multiply(units));
  }

  /* ---------------------------------------------------------------- families and pledges */

  @Transactional(readOnly = true)
  public FamiliesResponse families(Person actor, String dept, Long yearId) {
    FinanceDepartment d = access.require(actor, dept, Capability.READ);
    FinanceYear y = year(d, yearId);
    Optional<FinanceYear> previous =
        years.findFirstByDepartmentIdAndStartsOnBeforeOrderByStartsOnDesc(d.getId(), y.getStartsOn());

    Map<Long, FinancePledge> takhmeen = new HashMap<>();
    Map<Long, FinancePledge> zabihat = new HashMap<>();
    for (FinancePledge p : pledges.findByYearId(y.getId())) {
      (p.getKind() == Kind.TAKHMEEN ? takhmeen : zabihat).put(p.getPersonId(), p);
    }
    Map<Long, FinancePledge> lastYear = new HashMap<>();
    previous.ifPresent(prev -> pledges.findByYearId(prev.getId()).stream()
        .filter(p -> p.getKind() == Kind.TAKHMEEN)
        .forEach(p -> lastYear.put(p.getPersonId(), p)));

    Map<Long, BigDecimal> takhmeenPaid = new HashMap<>();
    Map<Long, BigDecimal> zabihatPaid = new HashMap<>();
    for (FinancePayment pay : payments.findByYearId(y.getId())) {
      if (pay.isVoided() || pay.getKind() == FinancePayment.Kind.OTHER) continue;
      (pay.getKind() == FinancePayment.Kind.TAKHMEEN ? takhmeenPaid : zabihatPaid)
          .merge(pay.getPersonId(), pay.getAmount(), BigDecimal::add);
    }

    // Post-dated checks still held towards takhmeen or Zabihat. Shown beside the balance, never taken off it.
    Map<Long, BigDecimal> held = new HashMap<>();
    for (FinancePostDatedCheck c : checks.findByYearIdAndStatus(y.getId(), FinancePostDatedCheck.Status.HELD)) {
      if (c.getKind() != FinancePayment.Kind.OTHER) held.merge(c.getPersonId(), c.getAmount(), BigDecimal::add);
    }

    // Every current head of family, plus anyone who has a pledge or a payment this year but is no
    // longer one, so a figure never disappears from the list.
    Map<Long, Person> people = new LinkedHashMap<>();
    Map<Long, Boolean> active = new HashMap<>();
    for (Person p : persons.findActiveHofs(Instant.now())) {
      people.put(p.getId(), p);
      active.put(p.getId(), true);
    }
    List<Long> others = new ArrayList<>();
    takhmeen.keySet().stream().filter(id -> !people.containsKey(id)).forEach(others::add);
    zabihat.keySet().stream().filter(id -> !people.containsKey(id) && !others.contains(id)).forEach(others::add);
    takhmeenPaid.keySet().stream().filter(id -> !people.containsKey(id) && !others.contains(id)).forEach(others::add);
    zabihatPaid.keySet().stream().filter(id -> !people.containsKey(id) && !others.contains(id)).forEach(others::add);
    held.keySet().stream().filter(id -> !people.containsKey(id) && !others.contains(id)).forEach(others::add);
    persons.findAllById(others).forEach(p -> people.put(p.getId(), p));

    List<FamilyRow> rows = new ArrayList<>();
    BigDecimal takhmeenTotal = BigDecimal.ZERO;
    BigDecimal zabihatTotal = BigDecimal.ZERO;
    BigDecimal collected = BigDecimal.ZERO;
    BigDecimal outstanding = BigDecimal.ZERO;
    BigDecimal checksHeld = BigDecimal.ZERO;
    int done = 0;
    for (Person p : people.values()) {
      FinancePledge t = takhmeen.get(p.getId());
      FinancePledge z = zabihat.get(p.getId());
      if (t != null) {
        done++;
        takhmeenTotal = takhmeenTotal.add(t.getAmount());
      }
      if (z != null) zabihatTotal = zabihatTotal.add(z.getAmount());
      BigDecimal tPaid = takhmeenPaid.getOrDefault(p.getId(), BigDecimal.ZERO);
      BigDecimal zPaid = zabihatPaid.getOrDefault(p.getId(), BigDecimal.ZERO);
      BigDecimal due = amountOf(t).add(amountOf(z));
      BigDecimal paid = tPaid.add(zPaid);
      BigDecimal balance = due.subtract(paid);
      collected = collected.add(paid);
      if (balance.signum() > 0) outstanding = outstanding.add(balance);
      rows.add(new FamilyRow(p.getId(), p.getItsNumber(), displayName(p),
          active.getOrDefault(p.getId(), false), toDto(lastYear.get(p.getId())), toDto(t), toDto(z),
          money(tPaid), money(zPaid), money(balance), status(t != null, due, paid),
          money(held.getOrDefault(p.getId(), BigDecimal.ZERO))));
      checksHeld = checksHeld.add(held.getOrDefault(p.getId(), BigDecimal.ZERO));
    }
    rows.sort(Comparator.comparing(FamilyRow::name, String.CASE_INSENSITIVE_ORDER));
    return new FamiliesResponse(toDto(y), previous.map(FinanceYear::getLabel).orElse(null),
        new Totals(rows.size(), done, money(takhmeenTotal), money(zabihatTotal), money(collected),
            money(outstanding), money(checksHeld)), rows);
  }

  public PledgeDto savePledge(Person actor, String dept, Long yearId, Long personId, Kind kind, SavePledgeRequest req) {
    FinanceDepartment d = access.require(actor, dept, Capability.PLEDGE);
    FinanceYear y = openYear(d, yearId);
    if (!persons.existsById(personId)) throw new NotFoundException("Family not found");
    FinancePledge saved = upsert(d, y, personId, kind, req.units(), req.amount(), req.overrideReason(),
        req.note(), false, actor);
    return toDto(saved);
  }

  public void deletePledge(Person actor, String dept, Long yearId, Long personId, Kind kind) {
    FinanceDepartment d = access.require(actor, dept, Capability.PLEDGE);
    FinanceYear y = openYear(d, yearId);
    FinancePledge p = pledges.findByYearIdAndPersonIdAndKind(y.getId(), personId, kind)
        .orElseThrow(() -> new NotFoundException("Nothing recorded for this family"));
    FinancePayment.Kind paymentKind = FinancePayment.Kind.valueOf(kind.name());
    boolean paidAgainst = payments.findByYearIdAndPersonIdAndKind(y.getId(), personId, paymentKind).stream()
        .anyMatch(pay -> !pay.isVoided());
    if (paidAgainst) {
      throw new ConflictException("Payments have been recorded for this family, so this cannot be removed. "
          + "Change the amount instead.");
    }
    boolean checksHeldAgainst = checks.findByYearIdAndPersonIdOrderByCheckDateAscIdAsc(y.getId(), personId).stream()
        .anyMatch(c -> c.isHeld() && c.getKind() == paymentKind);
    if (checksHeldAgainst) {
      throw new ConflictException("Post-dated checks are held for this family, so this cannot be removed. "
          + "Change the amount instead.");
    }
    audit.record(d, "PLEDGE", p.getId(), "DELETE", auditView(p), null, actor);
    pledges.delete(p);
  }

  private FinancePledge upsert(FinanceDepartment d, FinanceYear y, Long personId, Kind kind, BigDecimal units,
      BigDecimal amount, String reason, String note, boolean imported, Person actor) {
    if (amount == null || amount.signum() < 0) throw new IllegalArgumentException("Enter an amount of 0 or more.");
    BigDecimal finalAmount = money(amount);
    BigDecimal calculated = null;
    String cleanReason = blankToNull(reason);
    if (kind == Kind.TAKHMEEN) {
      calculated = calculate(y, units);
      boolean followsRule = calculated != null && calculated.compareTo(finalAmount) == 0;
      if (followsRule) {
        cleanReason = null;
      } else if (cleanReason == null) {
        throw new IllegalArgumentException("Give a short reason when the amount is different from the unit rule.");
      }
    } else {
      // Zabihat is whatever the family gives; no units, no rule, no reason.
      units = null;
      cleanReason = null;
    }

    FinancePledge p = pledges.findByYearIdAndPersonIdAndKind(y.getId(), personId, kind).orElse(null);
    Object before = p == null ? null : auditView(p);
    if (p == null) {
      p = new FinancePledge();
      p.setYear(y);
      p.setPersonId(personId);
      p.setKind(kind);
      p.setPledgedOn(LocalDate.now());
      p.setPledgedBy(actor.getId());
    }
    p.setUnits(units);
    p.setCalculatedAmount(calculated);
    p.setAmount(finalAmount);
    p.setOverrideReason(cleanReason);
    p.setNote(blankToNull(note));
    p.setImported(imported);
    p.setUpdatedAt(OffsetDateTime.now());
    p.setUpdatedBy(actor.getId());
    pledges.save(p);
    audit.record(d, "PLEDGE", p.getId(), imported ? "IMPORT" : before == null ? "CREATE" : "UPDATE",
        before, auditView(p), actor);
    return p;
  }

  /* ---------------------------------------------------------------- import */

  /**
   * Brings in the figures from the spreadsheet. Rows entered by hand in the app are never
   * overwritten; rows from an earlier import are replaced, so the import can be run again.
   */
  public ImportResult importPledges(Person actor, String dept, Long yearId, ImportRequest req) {
    FinanceDepartment d = access.require(actor, dept, Capability.MANAGE);
    FinanceYear y = year(d, yearId);
    if (y.getStatus() == FinanceYear.Status.CLOSED) throw new ConflictException("This year is closed.");

    int takhmeenSaved = 0;
    int zabihatSaved = 0;
    int skipped = 0;
    int paymentsSaved = 0;
    int paymentsSkipped = 0;
    List<String> unknown = new ArrayList<>();
    for (ImportRow row : req.rows()) {
      String its = row.itsNumber() == null ? "" : row.itsNumber().trim();
      Optional<Person> person = its.isEmpty() ? Optional.empty() : persons.findByItsNumber(its);
      if (person.isEmpty()) {
        unknown.add(its.isEmpty() ? "(no ITS)" : its);
        continue;
      }
      Long personId = person.get().getId();
      // No units and no amount means takhmeen was not done for this family; leave it as not done.
      boolean hasTakhmeen = row.amount() != null && (row.amount().signum() > 0 || row.units() != null);
      if (hasTakhmeen) {
        if (handEntered(y, personId, Kind.TAKHMEEN)) {
          skipped++;
        } else {
          // The sheet's notes are about payments, so they go on the opening payment below.
          upsert(d, y, personId, Kind.TAKHMEEN, row.units(), row.amount(), IMPORT_REASON, null, true, actor);
          takhmeenSaved++;
        }
      }
      if (row.zabihatAmount() != null && row.zabihatAmount().signum() > 0) {
        if (handEntered(y, personId, Kind.ZABIHAT)) {
          skipped++;
        } else {
          upsert(d, y, personId, Kind.ZABIHAT, null, row.zabihatAmount(), null, null, true, actor);
          zabihatSaved++;
        }
      }
      FinancePayment.Method method = method(row.paymentMethod());
      if (row.paidAmount() != null && row.paidAmount().signum() > 0) {
        if (importOpeningPayment(d, y, personId, FinancePayment.Kind.TAKHMEEN, row.paidAmount(), method, row.note(), actor)) {
          paymentsSaved++;
        } else {
          paymentsSkipped++;
        }
      }
      if (row.zabihatPaid() != null && row.zabihatPaid().signum() > 0) {
        if (importOpeningPayment(d, y, personId, FinancePayment.Kind.ZABIHAT, row.zabihatPaid(), method, null, actor)) {
          paymentsSaved++;
        } else {
          paymentsSkipped++;
        }
      }
    }
    return new ImportResult(takhmeenSaved, zabihatSaved, skipped, unknown, paymentsSaved, paymentsSkipped);
  }

  /**
   * The sheet holds one "received so far" figure per family, so it comes in as a single opening
   * payment. Once the treasurer has recorded a payment by hand for that family, the opening
   * payment is left alone: importing again would count the same money twice.
   */
  private boolean importOpeningPayment(FinanceDepartment d, FinanceYear y, Long personId, FinancePayment.Kind kind,
      BigDecimal amount, FinancePayment.Method method, String note, Person actor) {
    List<FinancePayment> existing = payments.findByYearIdAndPersonIdAndKind(y.getId(), personId, kind);
    if (existing.stream().anyMatch(p -> !p.isImported() && !p.isVoided())) return false;
    for (FinancePayment old : existing) {
      if (!old.isImported()) continue;
      audit.record(d, "PAYMENT", old.getId(), "DELETE", auditView(old), null, actor);
      payments.delete(old);
    }
    FinancePayment p = new FinancePayment();
    p.setYearId(y.getId());
    p.setPersonId(personId);
    p.setKind(kind);
    p.setPaidOn(LocalDate.now());
    p.setMethod(method);
    p.setAmount(money(amount));
    String cleanNote = blankToNull(note);
    String text = cleanNote == null ? OPENING_NOTE : OPENING_NOTE + ". " + cleanNote;
    p.setNote(text.length() > 500 ? text.substring(0, 500) : text);
    p.setImported(true);
    p.setRecordedBy(actor.getId());
    payments.save(p);
    audit.record(d, "PAYMENT", p.getId(), "IMPORT", null, auditView(p), actor);
    return true;
  }

  private static FinancePayment.Method method(String raw) {
    if (raw == null) return null;
    try {
      return FinancePayment.Method.valueOf(raw.trim().toUpperCase());
    } catch (IllegalArgumentException e) {
      return null;
    }
  }

  private boolean handEntered(FinanceYear y, Long personId, Kind kind) {
    return pledges.findByYearIdAndPersonIdAndKind(y.getId(), personId, kind)
        .map(p -> !p.isImported()).orElse(false);
  }

  /* ---------------------------------------------------------------- audit */

  @Transactional(readOnly = true)
  public List<AuditDto> audit(Person actor, String dept) {
    FinanceDepartment d = access.require(actor, dept, Capability.MANAGE);
    List<FinanceAuditLog> logs = auditLogs.findTop200ByDepartmentIdOrderByAtDescIdDesc(d.getId());
    Map<Long, String> names = new HashMap<>();
    persons.findAllById(logs.stream().map(FinanceAuditLog::getActorId).filter(id -> id != null).distinct().toList())
        .forEach(p -> names.put(p.getId(), p.getFirstName() + " " + p.getLastName()));
    return logs.stream()
        .map(l -> new AuditDto(l.getId(), l.getEntity(), l.getEntityId(), l.getAction(), l.getBeforeJson(),
            l.getAfterJson(), names.get(l.getActorId()), l.getAt()))
        .toList();
  }

  /* ---------------------------------------------------------------- helpers */

  FinanceYear year(FinanceDepartment d, Long yearId) {
    return years.findById(yearId)
        .filter(y -> y.getDepartment().getId().equals(d.getId()))
        .orElseThrow(() -> new NotFoundException("Year not found"));
  }

  FinanceYear openYear(FinanceDepartment d, Long yearId) {
    FinanceYear y = year(d, yearId);
    if (y.getStatus() != FinanceYear.Status.OPEN) {
      throw new ConflictException(y.getStatus() == FinanceYear.Status.DRAFT
          ? "This year has not been opened yet."
          : "This year is closed.");
    }
    return y;
  }

  static BigDecimal money(BigDecimal v) {
    return v.setScale(2, RoundingMode.HALF_UP);
  }

  static String blankToNull(String s) {
    return s == null || s.isBlank() ? null : s.trim();
  }

  static YearDto toDto(FinanceYear y) {
    return new YearDto(y.getId(), y.getLabel(), y.getStartsOn(), y.getEndsOn(), y.getFirstUnitRate(),
        y.getMultiUnitRate(), y.getStatus().name());
  }

  static BigDecimal amountOf(FinancePledge p) {
    return p == null ? BigDecimal.ZERO : p.getAmount();
  }

  static String displayName(Person p) {
    return p.getLastName() + ", " + p.getFirstName();
  }

  /** Where a commitment stands. A takhmeen of nothing, once recorded, counts as paid. */
  static String status(boolean recorded, BigDecimal due, BigDecimal paid) {
    if (!recorded) return "NOT_DONE";
    if (paid.compareTo(due) >= 0) return "PAID";
    return paid.signum() == 0 ? "UNPAID" : "PART_PAID";
  }

  /** What the audit trail keeps for a payment. */
  static Map<String, Object> auditView(FinancePayment p) {
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("personId", p.getPersonId());
    m.put("payerName", p.getPayerName());
    m.put("kind", p.getKind().name());
    m.put("contributionId", p.getContributionId());
    m.put("paidOn", String.valueOf(p.getPaidOn()));
    m.put("method", p.getMethod() == null ? null : p.getMethod().name());
    m.put("reference", p.getReference());
    m.put("amount", p.getAmount());
    m.put("voidReason", p.getVoidReason());
    return m;
  }

  static PledgeDto toDto(FinancePledge p) {
    if (p == null) return null;
    return new PledgeDto(p.getUnits(), p.getCalculatedAmount(), p.getAmount(), p.getOverrideReason(), p.getNote(),
        p.getPledgedOn(), p.isImported());
  }

  /** What the audit trail keeps for a pledge. */
  private static Map<String, Object> auditView(FinancePledge p) {
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("personId", p.getPersonId());
    m.put("kind", p.getKind().name());
    m.put("units", p.getUnits());
    m.put("amount", p.getAmount());
    m.put("overrideReason", p.getOverrideReason());
    m.put("note", p.getNote());
    return m;
  }
}
