package com.acme.rsvp.finance;

import static com.acme.rsvp.finance.FinanceService.amountOf;
import static com.acme.rsvp.finance.FinanceService.auditView;
import static com.acme.rsvp.finance.FinanceService.blankToNull;
import static com.acme.rsvp.finance.FinanceService.displayName;
import static com.acme.rsvp.finance.FinanceService.money;
import static com.acme.rsvp.finance.FinanceService.status;
import static com.acme.rsvp.finance.FinanceService.toDto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.acme.rsvp.exception.ConflictException;
import com.acme.rsvp.exception.NotFoundException;
import com.acme.rsvp.finance.FinanceAccess.Capability;
import com.acme.rsvp.finance.FinanceDtos.ContributionDto;
import com.acme.rsvp.finance.FinanceDtos.ContributionTypeDto;
import com.acme.rsvp.finance.FinanceDtos.FamiliesResponse;
import com.acme.rsvp.finance.FinanceDtos.FamilyAccount;
import com.acme.rsvp.finance.FinanceDtos.FamilyRow;
import com.acme.rsvp.finance.FinanceDtos.MethodTotal;
import com.acme.rsvp.finance.FinanceDtos.PaymentDto;
import com.acme.rsvp.finance.FinanceDtos.PaymentLine;
import com.acme.rsvp.finance.FinanceDtos.Position;
import com.acme.rsvp.finance.FinanceDtos.RecordPaymentRequest;
import com.acme.rsvp.finance.FinanceDtos.SaveContributionRequest;
import com.acme.rsvp.finance.FinanceDtos.StatusCount;
import com.acme.rsvp.finance.FinanceDtos.Summary;
import com.acme.rsvp.finance.FinancePayment.Kind;
import com.acme.rsvp.finance.FinancePayment.Method;
import com.acme.rsvp.model.Person;
import com.acme.rsvp.repository.PersonRepository;

/**
 * Collection: payments, one-off contributions, a family's account and the year's summary.
 * As in FinanceService, every public method starts by asking FinanceAccess.
 */
@Service
@Transactional
public class FinanceCollectionService {

  private final FinanceAccess access;
  private final FinanceAuditService audit;
  private final FinanceService finance;
  private final FinancePledgeRepository pledges;
  private final FinancePaymentRepository payments;
  private final FinanceContributionRepository contributions;
  private final FinanceContributionTypeRepository types;
  private final PersonRepository persons;
  private final FinancePostDatedCheckRepository checks;
  private final FinanceCheckService checkService;

  public FinanceCollectionService(FinanceAccess access, FinanceAuditService audit, FinanceService finance,
      FinancePledgeRepository pledges, FinancePaymentRepository payments,
      FinanceContributionRepository contributions, FinanceContributionTypeRepository types,
      PersonRepository persons, FinancePostDatedCheckRepository checks, FinanceCheckService checkService) {
    this.checks = checks;
    this.checkService = checkService;
    this.access = access;
    this.audit = audit;
    this.finance = finance;
    this.pledges = pledges;
    this.payments = payments;
    this.contributions = contributions;
    this.types = types;
    this.persons = persons;
  }

  /* ---------------------------------------------------------------- payments */

  /** Records one check or transfer, split over one or more lines. All lines are saved, or none. */
  public List<PaymentDto> recordPayment(Person actor, String dept, Long yearId, RecordPaymentRequest req) {
    FinanceDepartment d = access.require(actor, dept, Capability.COLLECT);
    FinanceYear y = finance.openYear(d, yearId);
    Method method = method(req.method());
    // A day's grace, because the server's clock may be a few hours ahead of the treasurer's.
    if (req.paidOn().isAfter(LocalDate.now().plusDays(1))) {
      throw new IllegalArgumentException("The payment date cannot be in the future.");
    }
    if (req.personId() != null && !persons.existsById(req.personId())) throw new NotFoundException("Family not found");

    // Every line is checked before any is saved, so a payment is never left half recorded.
    Set<String> seen = new HashSet<>();
    List<FinancePayment> lines = new ArrayList<>();
    for (PaymentLine line : req.lines()) {
      Kind kind = kind(line.kind());
      if (!seen.add(kind + ":" + line.contributionId())) {
        throw new IllegalArgumentException("The same item appears twice in this payment.");
      }
      FinancePayment p = new FinancePayment();
      p.setYearId(y.getId());
      p.setKind(kind);
      p.setPersonId(req.personId());
      p.setPayerName(blankToNull(req.payerName()));
      if (kind == Kind.OTHER) {
        FinanceContribution c = contribution(d, line.contributionId());
        if (!c.getYearId().equals(y.getId())) throw new NotFoundException("Contribution not found");
        p.setContributionId(c.getId());
        // The payment belongs to whoever the contribution is recorded against.
        p.setPersonId(c.getPersonId());
        p.setPayerName(c.getPersonId() == null ? c.getPayerName() : null);
      } else {
        if (line.contributionId() != null) throw new IllegalArgumentException("Only an other contribution names an entry.");
        if (req.personId() == null) throw new IllegalArgumentException("Choose the family this payment is from.");
        p.setPayerName(null);
      }
      p.setPaidOn(req.paidOn());
      p.setMethod(method);
      p.setReference(blankToNull(req.reference()));
      p.setAmount(money(line.amount()));
      p.setNote(blankToNull(req.note()));
      p.setRecordedBy(actor.getId());
      lines.add(p);
    }
    for (FinancePayment p : lines) {
      payments.save(p);
      audit.record(d, "PAYMENT", p.getId(), "CREATE", null, auditView(p), actor);
    }
    return view(lines);
  }

  /** Cancels a wrong entry. The row stays in the history, marked as voided, and no longer counts. */
  public PaymentDto voidPayment(Person actor, String dept, Long paymentId, String reason) {
    FinanceDepartment d = access.require(actor, dept, Capability.COLLECT);
    FinancePayment p = payments.findById(paymentId).orElseThrow(() -> new NotFoundException("Payment not found"));
    finance.openYear(d, p.getYearId());
    if (p.isVoided()) throw new ConflictException("This payment has already been voided.");
    if (checks.existsByPaymentId(p.getId())) {
      throw new ConflictException("This payment came from a post-dated check. On the Checks screen, mark the check "
          + "as returned, or put it back if it was marked deposited by mistake.");
    }
    Object before = auditView(p);
    p.setVoidedAt(OffsetDateTime.now());
    p.setVoidedBy(actor.getId());
    p.setVoidReason(reason.trim());
    audit.record(d, "PAYMENT", p.getId(), "VOID", before, auditView(p), actor);
    return view(List.of(p)).get(0);
  }

  /* ---------------------------------------------------------------- one family */

  @Transactional(readOnly = true)
  public FamilyAccount account(Person actor, String dept, Long yearId, Long personId) {
    FinanceDepartment d = access.require(actor, dept, Capability.READ);
    FinanceYear y = finance.year(d, yearId);
    Person family = persons.findById(personId).orElseThrow(() -> new NotFoundException("Family not found"));

    FinancePledge takhmeen = pledges.findByYearIdAndPersonIdAndKind(y.getId(), personId, FinancePledge.Kind.TAKHMEEN).orElse(null);
    FinancePledge zabihat = pledges.findByYearIdAndPersonIdAndKind(y.getId(), personId, FinancePledge.Kind.ZABIHAT).orElse(null);
    List<FinancePayment> all = payments.findByYearIdAndPersonIdOrderByPaidOnDescIdDesc(y.getId(), personId);
    BigDecimal takhmeenPaid = paid(all, Kind.TAKHMEEN);
    BigDecimal zabihatPaid = paid(all, Kind.ZABIHAT);
    BigDecimal due = amountOf(takhmeen).add(amountOf(zabihat));

    List<FinanceContribution> own = contributions.findByYearIdAndPersonIdOrderByForDateDescIdDesc(y.getId(), personId);
    return new FamilyAccount(toDto(y), family.getId(), family.getItsNumber(), displayName(family),
        toDto(takhmeen), toDto(zabihat), money(takhmeenPaid), money(zabihatPaid),
        money(amountOf(takhmeen).subtract(takhmeenPaid)), money(amountOf(zabihat).subtract(zabihatPaid)),
        status(takhmeen != null, due, takhmeenPaid.add(zabihatPaid)),
        view(all), contributionViews(d, own, all), checkService.forFamily(y.getId(), personId));
  }

  /* ---------------------------------------------------------------- one-off contributions */

  @Transactional(readOnly = true)
  public List<ContributionTypeDto> contributionTypes(Person actor, String dept) {
    FinanceDepartment d = access.require(actor, dept, Capability.READ);
    return types.findByDepartmentIdOrderBySortOrderAscNameAsc(d.getId()).stream()
        .filter(FinanceContributionType::isActive)
        .map(t -> new ContributionTypeDto(t.getId(), t.getCode(), t.getName(), t.getSuggestedAmount()))
        .toList();
  }

  @Transactional(readOnly = true)
  public List<ContributionDto> contributions(Person actor, String dept, Long yearId) {
    FinanceDepartment d = access.require(actor, dept, Capability.READ);
    FinanceYear y = finance.year(d, yearId);
    List<FinancePayment> other = payments.findByYearId(y.getId()).stream().filter(p -> p.getKind() == Kind.OTHER).toList();
    return contributionViews(d, contributions.findByYearIdOrderByForDateDescIdDesc(y.getId()), other);
  }

  public ContributionDto createContribution(Person actor, String dept, Long yearId, SaveContributionRequest req) {
    FinanceDepartment d = access.require(actor, dept, Capability.COLLECT);
    FinanceYear y = finance.openYear(d, yearId);
    FinanceContribution c = new FinanceContribution();
    c.setYearId(y.getId());
    c.setRecordedBy(actor.getId());
    apply(d, c, req);
    contributions.save(c);
    audit.record(d, "CONTRIBUTION", c.getId(), "CREATE", null, contributionAudit(c), actor);
    return contributionViews(d, List.of(c), List.of()).get(0);
  }

  public ContributionDto updateContribution(Person actor, String dept, Long contributionId, SaveContributionRequest req) {
    FinanceDepartment d = access.require(actor, dept, Capability.COLLECT);
    FinanceContribution c = contribution(d, contributionId);
    finance.openYear(d, c.getYearId());
    Object before = contributionAudit(c);
    boolean giverChanged = !java.util.Objects.equals(c.getPersonId(), req.personId())
        || (req.personId() == null && !java.util.Objects.equals(c.getPayerName(), blankToNull(req.payerName())));
    if (giverChanged && payments.existsByContributionId(c.getId())) {
      throw new ConflictException("Payments have been recorded against this entry, so who it is from cannot be changed.");
    }
    apply(d, c, req);
    c.setUpdatedAt(OffsetDateTime.now());
    audit.record(d, "CONTRIBUTION", c.getId(), "UPDATE", before, contributionAudit(c), actor);
    List<FinancePayment> own = payments.findByYearId(c.getYearId()).stream()
        .filter(p -> c.getId().equals(p.getContributionId())).toList();
    return contributionViews(d, List.of(c), own).get(0);
  }

  public void deleteContribution(Person actor, String dept, Long contributionId) {
    FinanceDepartment d = access.require(actor, dept, Capability.COLLECT);
    FinanceContribution c = contribution(d, contributionId);
    finance.openYear(d, c.getYearId());
    if (payments.existsByContributionId(c.getId())) {
      throw new ConflictException("Payments have been recorded against this entry, so it cannot be removed.");
    }
    if (checks.existsByContributionId(c.getId())) {
      throw new ConflictException("Post-dated checks have been recorded against this entry, so it cannot be removed.");
    }
    audit.record(d, "CONTRIBUTION", c.getId(), "DELETE", contributionAudit(c), null, actor);
    contributions.delete(c);
  }

  private void apply(FinanceDepartment d, FinanceContribution c, SaveContributionRequest req) {
    FinanceContributionType type = types.findById(req.typeId())
        .filter(t -> t.getDepartmentId().equals(d.getId()))
        .orElseThrow(() -> new NotFoundException("Contribution type not found"));
    String payer = blankToNull(req.payerName());
    if (req.personId() == null && payer == null) {
      throw new IllegalArgumentException("Choose a family, or type the name of the person giving.");
    }
    if (req.personId() != null && !persons.existsById(req.personId())) throw new NotFoundException("Family not found");
    c.setTypeId(type.getId());
    c.setPersonId(req.personId());
    c.setPayerName(req.personId() == null ? payer : null);
    c.setForDate(req.forDate());
    c.setAmount(money(req.amount()));
    c.setNote(blankToNull(req.note()));
  }

  /* ---------------------------------------------------------------- summary */

  @Transactional(readOnly = true)
  public Summary summary(Person actor, String dept, Long yearId) {
    FamiliesResponse list = finance.families(actor, dept, yearId);
    FinanceDepartment d = access.require(actor, dept, Capability.READ);
    FinanceYear y = finance.year(d, yearId);

    BigDecimal takhmeenPaid = BigDecimal.ZERO;
    BigDecimal zabihatPaid = BigDecimal.ZERO;
    BigDecimal takhmeenDue = BigDecimal.ZERO;
    BigDecimal zabihatDue = BigDecimal.ZERO;
    Map<String, Integer> statuses = new LinkedHashMap<>();
    for (String s : List.of("PAID", "PART_PAID", "UNPAID", "NOT_DONE")) statuses.put(s, 0);
    for (FamilyRow f : list.families()) {
      statuses.merge(f.status(), 1, Integer::sum);
      takhmeenPaid = takhmeenPaid.add(f.takhmeenPaid());
      zabihatPaid = zabihatPaid.add(f.zabihatPaid());
      BigDecimal t = (f.takhmeen() == null ? BigDecimal.ZERO : f.takhmeen().amount()).subtract(f.takhmeenPaid());
      BigDecimal z = (f.zabihat() == null ? BigDecimal.ZERO : f.zabihat().amount()).subtract(f.zabihatPaid());
      if (t.signum() > 0) takhmeenDue = takhmeenDue.add(t);
      if (z.signum() > 0) zabihatDue = zabihatDue.add(z);
    }

    List<FinancePayment> live = payments.findByYearId(y.getId()).stream().filter(p -> !p.isVoided()).toList();
    Map<Long, BigDecimal> paidByContribution = new HashMap<>();
    Map<Method, BigDecimal> amountByMethod = new EnumMap<>(Method.class);
    Map<Method, Integer> countByMethod = new EnumMap<>(Method.class);
    BigDecimal noMethodAmount = BigDecimal.ZERO;
    int noMethodCount = 0;
    for (FinancePayment p : live) {
      if (p.getKind() == Kind.OTHER) paidByContribution.merge(p.getContributionId(), p.getAmount(), BigDecimal::add);
      if (p.getMethod() == null) {
        noMethodAmount = noMethodAmount.add(p.getAmount());
        noMethodCount++;
      } else {
        amountByMethod.merge(p.getMethod(), p.getAmount(), BigDecimal::add);
        countByMethod.merge(p.getMethod(), 1, Integer::sum);
      }
    }
    BigDecimal otherPledged = BigDecimal.ZERO;
    BigDecimal otherPaid = BigDecimal.ZERO;
    BigDecimal otherDue = BigDecimal.ZERO;
    for (FinanceContribution c : contributions.findByYearIdOrderByForDateDescIdDesc(y.getId())) {
      BigDecimal paid = paidByContribution.getOrDefault(c.getId(), BigDecimal.ZERO);
      otherPledged = otherPledged.add(c.getAmount());
      otherPaid = otherPaid.add(paid);
      if (c.getAmount().compareTo(paid) > 0) otherDue = otherDue.add(c.getAmount().subtract(paid));
    }

    List<MethodTotal> byMethod = new ArrayList<>();
    for (Method m : Method.values()) {
      byMethod.add(new MethodTotal(m.name(), countByMethod.getOrDefault(m, 0),
          money(amountByMethod.getOrDefault(m, BigDecimal.ZERO))));
    }
    if (noMethodCount > 0) byMethod.add(new MethodTotal("NOT_RECORDED", noMethodCount, money(noMethodAmount)));

    Position takhmeen = new Position(list.totals().takhmeenTotal(), money(takhmeenPaid), money(takhmeenDue));
    Position zabihat = new Position(list.totals().zabihatTotal(), money(zabihatPaid), money(zabihatDue));
    Position other = new Position(money(otherPledged), money(otherPaid), money(otherDue));
    Position total = new Position(
        money(takhmeen.pledged().add(zabihat.pledged()).add(other.pledged())),
        money(takhmeen.collected().add(zabihat.collected()).add(other.collected())),
        money(takhmeen.outstanding().add(zabihat.outstanding()).add(other.outstanding())));
    return new Summary(toDto(y), list.families().size(), takhmeen, zabihat, other, total,
        statuses.entrySet().stream().map(e -> new StatusCount(e.getKey(), e.getValue())).toList(), byMethod);
  }

  /* ---------------------------------------------------------------- helpers */

  private FinanceContribution contribution(FinanceDepartment d, Long id) {
    if (id == null) throw new IllegalArgumentException("Choose which entry this payment is for.");
    FinanceContribution c = contributions.findById(id).orElseThrow(() -> new NotFoundException("Contribution not found"));
    finance.year(d, c.getYearId());   // refuses an entry that belongs to another department
    return c;
  }

  private static BigDecimal paid(List<FinancePayment> all, Kind kind) {
    return all.stream().filter(p -> !p.isVoided() && p.getKind() == kind)
        .map(FinancePayment::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
  }

  private static Kind kind(String raw) {
    try {
      return Kind.valueOf(raw.trim().toUpperCase());
    } catch (IllegalArgumentException e) {
      throw new IllegalArgumentException("Unknown kind of payment: " + raw);
    }
  }

  private static Method method(String raw) {
    try {
      return Method.valueOf(raw.trim().toUpperCase());
    } catch (IllegalArgumentException e) {
      throw new IllegalArgumentException("Choose how it was paid: check, Zelle or cash.");
    }
  }

  private Map<Long, Person> people(List<Long> ids) {
    Map<Long, Person> map = new HashMap<>();
    persons.findAllById(ids.stream().filter(id -> id != null).distinct().toList()).forEach(p -> map.put(p.getId(), p));
    return map;
  }

  private static String fullName(Person p) {
    return p == null ? null : p.getFirstName() + " " + p.getLastName();
  }

  private List<PaymentDto> view(List<FinancePayment> list) {
    List<Long> ids = new ArrayList<>();
    for (FinancePayment p : list) {
      ids.add(p.getPersonId());
      ids.add(p.getRecordedBy());
      ids.add(p.getVoidedBy());
    }
    Map<Long, Person> people = people(ids);
    Map<Long, String> contributionNames = new HashMap<>();
    Map<Long, FinanceContributionType> typeById = new HashMap<>();
    types.findAll().forEach(t -> typeById.put(t.getId(), t));
    contributions.findAllById(list.stream().map(FinancePayment::getContributionId).filter(id -> id != null).distinct().toList())
        .forEach(c -> contributionNames.put(c.getId(), typeById.get(c.getTypeId()).getName()));
    Set<Long> fromCheck = new HashSet<>();
    if (!list.isEmpty()) {
      checks.findByPaymentIdIn(list.stream().map(FinancePayment::getId).toList()).forEach(c -> fromCheck.add(c.getPaymentId()));
    }
    return list.stream().map(p -> new PaymentDto(p.getId(), p.getPersonId(),
        p.getPersonId() == null ? p.getPayerName() : displayName(people.get(p.getPersonId())),
        p.getKind().name(), p.getContributionId(), contributionNames.get(p.getContributionId()), p.getPaidOn(),
        p.getMethod() == null ? null : p.getMethod().name(), p.getReference(), p.getAmount(), p.getNote(),
        p.isImported(), fullName(people.get(p.getRecordedBy())), p.getCreatedAt(), p.isVoided(), p.getVoidReason(),
        fullName(people.get(p.getVoidedBy())), fromCheck.contains(p.getId()))).toList();
  }

  /** Each contribution with what has been paid against it. candidates may hold other payments too. */
  private List<ContributionDto> contributionViews(FinanceDepartment d, List<FinanceContribution> list,
      List<FinancePayment> candidates) {
    Map<Long, FinanceContributionType> typeById = new HashMap<>();
    types.findByDepartmentIdOrderBySortOrderAscNameAsc(d.getId()).forEach(t -> typeById.put(t.getId(), t));
    Map<Long, Person> people = people(list.stream().map(FinanceContribution::getPersonId).toList());
    Map<Long, List<FinancePayment>> byContribution = new HashMap<>();
    for (FinancePayment p : candidates) {
      if (p.getContributionId() != null) byContribution.computeIfAbsent(p.getContributionId(), k -> new ArrayList<>()).add(p);
    }
    List<ContributionDto> out = new ArrayList<>();
    for (FinanceContribution c : list) {
      List<FinancePayment> own = byContribution.getOrDefault(c.getId(), List.of());
      BigDecimal paid = paid(own, Kind.OTHER);
      Person person = people.get(c.getPersonId());
      out.add(new ContributionDto(c.getId(), c.getTypeId(), typeById.get(c.getTypeId()).getName(), c.getPersonId(),
          person == null ? null : person.getItsNumber(), person == null ? c.getPayerName() : displayName(person),
          c.getForDate(), c.getAmount(), money(paid), money(c.getAmount().subtract(paid)),
          status(true, c.getAmount(), paid), c.getNote(), view(own)));
    }
    return out;
  }

  private static Map<String, Object> contributionAudit(FinanceContribution c) {
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("typeId", c.getTypeId());
    m.put("personId", c.getPersonId());
    m.put("payerName", c.getPayerName());
    m.put("forDate", String.valueOf(c.getForDate()));
    m.put("amount", c.getAmount());
    m.put("note", c.getNote());
    return m;
  }
}
