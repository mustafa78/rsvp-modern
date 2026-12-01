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

  private final FinanceAccess access;
  private final FinanceAuditService audit;
  private final FinanceYearRepository years;
  private final FinancePledgeRepository pledges;
  private final FinanceAuditLogRepository auditLogs;
  private final PersonRepository persons;

  public FinanceService(FinanceAccess access, FinanceAuditService audit, FinanceYearRepository years,
      FinancePledgeRepository pledges, FinanceAuditLogRepository auditLogs, PersonRepository persons) {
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
            access.has(actor, d, Capability.MANAGE)))
        .toList();
  }

  @Transactional(readOnly = true)
  public List<YearDto> years(Person actor, String dept) {
    FinanceDepartment d = access.require(actor, dept, Capability.READ);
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

    // Every current head of family, plus anyone who has a pledge this year but is no longer one,
    // so a figure never disappears from the list.
    Map<Long, Person> people = new LinkedHashMap<>();
    Map<Long, Boolean> active = new HashMap<>();
    for (Person p : persons.findActiveHofs(Instant.now())) {
      people.put(p.getId(), p);
      active.put(p.getId(), true);
    }
    List<Long> others = new ArrayList<>();
    takhmeen.keySet().stream().filter(id -> !people.containsKey(id)).forEach(others::add);
    zabihat.keySet().stream().filter(id -> !people.containsKey(id) && !others.contains(id)).forEach(others::add);
    persons.findAllById(others).forEach(p -> people.put(p.getId(), p));

    List<FamilyRow> rows = new ArrayList<>();
    BigDecimal takhmeenTotal = BigDecimal.ZERO;
    BigDecimal zabihatTotal = BigDecimal.ZERO;
    int done = 0;
    for (Person p : people.values()) {
      FinancePledge t = takhmeen.get(p.getId());
      FinancePledge z = zabihat.get(p.getId());
      if (t != null) {
        done++;
        takhmeenTotal = takhmeenTotal.add(t.getAmount());
      }
      if (z != null) zabihatTotal = zabihatTotal.add(z.getAmount());
      rows.add(new FamilyRow(p.getId(), p.getItsNumber(), p.getLastName() + ", " + p.getFirstName(),
          active.getOrDefault(p.getId(), false), toDto(lastYear.get(p.getId())), toDto(t), toDto(z),
          t == null ? "NOT_DONE" : "DONE"));
    }
    rows.sort(Comparator.comparing(FamilyRow::name, String.CASE_INSENSITIVE_ORDER));
    return new FamiliesResponse(toDto(y), previous.map(FinanceYear::getLabel).orElse(null),
        new Totals(rows.size(), done, money(takhmeenTotal), money(zabihatTotal)), rows);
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
          upsert(d, y, personId, Kind.TAKHMEEN, row.units(), row.amount(), IMPORT_REASON, row.note(), true, actor);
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
    }
    return new ImportResult(takhmeenSaved, zabihatSaved, skipped, unknown);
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

  private FinanceYear year(FinanceDepartment d, Long yearId) {
    return years.findById(yearId)
        .filter(y -> y.getDepartment().getId().equals(d.getId()))
        .orElseThrow(() -> new NotFoundException("Year not found"));
  }

  private FinanceYear openYear(FinanceDepartment d, Long yearId) {
    FinanceYear y = year(d, yearId);
    if (y.getStatus() != FinanceYear.Status.OPEN) {
      throw new ConflictException(y.getStatus() == FinanceYear.Status.DRAFT
          ? "This year has not been opened yet."
          : "This year is closed.");
    }
    return y;
  }

  private static BigDecimal money(BigDecimal v) {
    return v.setScale(2, RoundingMode.HALF_UP);
  }

  private static String blankToNull(String s) {
    return s == null || s.isBlank() ? null : s.trim();
  }

  private static YearDto toDto(FinanceYear y) {
    return new YearDto(y.getId(), y.getLabel(), y.getStartsOn(), y.getEndsOn(), y.getFirstUnitRate(),
        y.getMultiUnitRate(), y.getStatus().name());
  }

  private static PledgeDto toDto(FinancePledge p) {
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
