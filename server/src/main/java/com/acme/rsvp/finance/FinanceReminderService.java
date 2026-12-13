package com.acme.rsvp.finance;

import static com.acme.rsvp.finance.FinanceService.blankToNull;
import static com.acme.rsvp.finance.FinanceService.money;

import java.math.BigDecimal;
import java.text.NumberFormat;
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
import org.springframework.web.util.HtmlUtils;

import com.acme.rsvp.exception.ConflictException;
import com.acme.rsvp.finance.FinanceAccess.Capability;
import com.acme.rsvp.finance.FinanceDtos.ContributionDto;
import com.acme.rsvp.finance.FinanceDtos.FamilyRow;
import com.acme.rsvp.finance.FinanceDtos.ReminderPreview;
import com.acme.rsvp.finance.FinanceDtos.ReminderRow;
import com.acme.rsvp.finance.FinanceDtos.SendRemindersRequest;
import com.acme.rsvp.finance.FinanceDtos.SendRemindersResult;
import com.acme.rsvp.model.Person;
import com.acme.rsvp.repository.PersonRepository;
import com.acme.rsvp.service.EmailService;

/**
 * Balance-due reminders. Nothing is sent on a schedule: the treasurer picks the families and
 * presses Send. Each email goes to one head of family and holds only that family's figures.
 *
 * <p>Amounts are never written to the application log or put in a subject line. When email is not
 * switched on, nothing is sent (the usual "log it instead" path would put balances in the log).
 */
@Service
@Transactional
public class FinanceReminderService {

  static final String EMAIL_OFF = "Email is not set up on this site, so no reminders were sent.";
  private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.US);

  private final FinanceAccess access;
  private final FinanceAuditService audit;
  private final FinanceService finance;
  private final FinanceCollectionService collection;
  private final FinanceReminderRepository reminders;
  private final FinanceDepartmentRepository departments;
  private final PersonRepository persons;
  private final EmailService email;
  private final FinancePostDatedCheckRepository checks;

  public FinanceReminderService(FinanceAccess access, FinanceAuditService audit, FinanceService finance,
      FinanceCollectionService collection, FinanceReminderRepository reminders,
      FinanceDepartmentRepository departments, PersonRepository persons, EmailService email,
      FinancePostDatedCheckRepository checks) {
    this.checks = checks;
    this.access = access;
    this.audit = audit;
    this.finance = finance;
    this.collection = collection;
    this.reminders = reminders;
    this.departments = departments;
    this.persons = persons;
    this.email = email;
  }

  /** What one family owes, line by line. */
  private record Line(String label, BigDecimal amount, BigDecimal paid) {
    BigDecimal balance() {
      return amount.subtract(paid);
    }
  }

  /** held is post-dated checks the treasurer is holding; the family is asked only for the rest. */
  private record Due(FamilyRow family, List<Line> lines, BigDecimal total, BigDecimal held) {
    BigDecimal toArrange() {
      return total.subtract(held).max(BigDecimal.ZERO);
    }
  }

  @Transactional(readOnly = true)
  public ReminderPreview preview(Person actor, String dept, Long yearId) {
    FinanceDepartment d = access.require(actor, dept, Capability.COLLECT);
    FinanceYear y = finance.year(d, yearId);
    Map<Long, Due> dues = dues(actor, dept, y);

    Map<Long, OffsetDateTime> last = new HashMap<>();
    Map<Long, Integer> times = new HashMap<>();
    for (FinanceReminder r : reminders.findByYearId(y.getId())) {
      last.merge(r.getPersonId(), r.getSentAt(), (a, b) -> a.isAfter(b) ? a : b);
      times.merge(r.getPersonId(), 1, Integer::sum);
    }
    Map<Long, String> emails = new HashMap<>();
    persons.findAllById(dues.keySet()).forEach(p -> emails.put(p.getId(), blankToNull(p.getEmail())));

    List<ReminderRow> rows = dues.values().stream()
        .map(due -> new ReminderRow(due.family().personId(), due.family().itsNumber(), due.family().name(),
            emails.get(due.family().personId()), money(due.total()), last.get(due.family().personId()),
            times.getOrDefault(due.family().personId(), 0), money(due.held())))
        .toList();
    return new ReminderPreview(FinanceService.toDto(y), email.isEnabled(), d.getPaymentInstructions(), rows);
  }

  public SendRemindersResult send(Person actor, String dept, Long yearId, SendRemindersRequest req) {
    FinanceDepartment d = access.require(actor, dept, Capability.COLLECT);
    FinanceYear y = finance.openYear(d, yearId);
    if (!email.isEnabled()) throw new ConflictException(EMAIL_OFF);

    String howToPay = blankToNull(req.howToPay());
    d.setPaymentInstructions(howToPay);
    departments.save(d);

    Map<Long, Due> dues = dues(actor, dept, y);
    Map<Long, Person> people = new HashMap<>();
    persons.findAllById(req.personIds()).forEach(p -> people.put(p.getId(), p));

    int sent = 0;
    int skipped = 0;
    List<String> failed = new ArrayList<>();
    Set<Long> seen = new HashSet<>();
    for (Long personId : req.personIds()) {
      if (!seen.add(personId)) continue;
      Due due = dues.get(personId);
      Person family = people.get(personId);
      // Paid in the meantime, or no address to send to.
      if (due == null || family == null || blankToNull(family.getEmail()) == null) {
        skipped++;
        continue;
      }
      boolean ok = email.sendPrivate(family.getEmail().trim(), subject(d, y),
          html(d, y, family, due, howToPay), text(d, y, family, due, howToPay));
      if (ok) {
        reminders.save(new FinanceReminder(y.getId(), personId, money(due.total()), actor.getId()));
        sent++;
      } else {
        failed.add(due.family().name());
      }
    }
    Map<String, Object> summary = new LinkedHashMap<>();
    summary.put("sent", sent);
    summary.put("failed", failed.size());
    summary.put("skipped", skipped);
    audit.record(d, "REMINDER", y.getId(), "SEND", null, summary, actor);
    return new SendRemindersResult(sent, failed, skipped);
  }

  /**
   * Every family that owes something this year, in name order, with the lines that make it up. A
   * family whose post-dated checks cover everything it owes is left out: there is nothing to ask for.
   */
  private Map<Long, Due> dues(Person actor, String dept, FinanceYear y) {
    Map<Long, BigDecimal> held = new HashMap<>();
    for (FinancePostDatedCheck c : checks.findByYearIdAndStatus(y.getId(), FinancePostDatedCheck.Status.HELD)) {
      held.merge(c.getPersonId(), c.getAmount(), BigDecimal::add);
    }
    Map<Long, List<ContributionDto>> owedContributions = new HashMap<>();
    for (ContributionDto c : collection.contributions(actor, dept, y.getId())) {
      if (c.personId() != null && c.balance().signum() > 0) {
        owedContributions.computeIfAbsent(c.personId(), k -> new ArrayList<>()).add(c);
      }
    }
    Map<Long, Due> out = new LinkedHashMap<>();
    for (FamilyRow f : finance.families(actor, dept, y.getId()).families()) {
      List<Line> lines = new ArrayList<>();
      if (f.takhmeen() != null) lines.add(new Line("Takhmeen", f.takhmeen().amount(), f.takhmeenPaid()));
      if (f.zabihat() != null) lines.add(new Line("Zabihat", f.zabihat().amount(), f.zabihatPaid()));
      for (ContributionDto c : owedContributions.getOrDefault(f.personId(), List.of())) {
        lines.add(new Line(c.typeName() + " (" + DAY.format(c.forDate()) + ")", c.amount(), c.paid()));
      }
      BigDecimal total = lines.stream().map(Line::balance).filter(b -> b.signum() > 0)
          .reduce(BigDecimal.ZERO, BigDecimal::add);
      BigDecimal checksHeld = held.getOrDefault(f.personId(), BigDecimal.ZERO);
      if (total.compareTo(checksHeld) > 0) out.put(f.personId(), new Due(f, lines, total, checksHeld));
    }
    return out;
  }

  /* ---------------------------------------------------------------- the email */

  /** No amount here: subject lines show in notifications and inbox lists. */
  private static String subject(FinanceDepartment d, FinanceYear y) {
    return d.getCode() + " contribution reminder for " + y.getLabel();
  }

  private static String usd(BigDecimal v) {
    NumberFormat f = NumberFormat.getCurrencyInstance(Locale.US);
    if (v.stripTrailingZeros().scale() <= 0) f.setMaximumFractionDigits(0);
    return f.format(v);
  }

  private static final String CLOSING =
      "If you have already paid, or a figure does not look right, please speak to the FMB treasurer.";

  private static String text(FinanceDepartment d, FinanceYear y, Person family, Due due, String howToPay) {
    StringBuilder t = new StringBuilder();
    t.append("Salaam ").append(family.getFirstName()).append(",\n\n")
        .append("This is a reminder of your ").append(d.getCode()).append(" contribution for ").append(y.getLabel()).append(".\n\n");
    for (Line l : due.lines()) {
      t.append(l.label()).append(": ").append(usd(l.amount())).append(", paid ").append(usd(l.paid()))
          .append(", balance ").append(usd(l.balance().max(BigDecimal.ZERO))).append("\n");
    }
    t.append("\nBalance due: ").append(usd(due.total())).append("\n");
    if (due.held().signum() > 0) {
      t.append("Post-dated checks we are holding: ").append(usd(due.held())).append("\n")
          .append("Still to arrange: ").append(usd(due.toArrange())).append("\n");
    }
    if (howToPay != null) t.append("\nHow to pay:\n").append(howToPay).append("\n");
    t.append("\n").append(CLOSING).append("\n\nAnjuman-e-Ezzi, Washington DC\n");
    return t.toString();
  }

  private static String html(FinanceDepartment d, FinanceYear y, Person family, Due due, String howToPay) {
    String cell = "padding: 8px 0; border-bottom: 1px solid #eeeeee;";
    StringBuilder h = new StringBuilder();
    h.append("<div style=\"font-family: Arial, sans-serif; max-width: 600px; margin: 0 auto;\">")
        .append("<div style=\"background: #6d28d9; padding: 24px; text-align: center;\">")
        .append("<h1 style=\"color: #ffffff; margin: 0; font-size: 22px;\">")
        .append(HtmlUtils.htmlEscape(d.getCode() + " contribution reminder")).append("</h1>")
        .append("<p style=\"color: #e9d5ff; margin: 6px 0 0 0; font-size: 14px;\">")
        .append(HtmlUtils.htmlEscape(y.getLabel())).append("</p></div>")
        .append("<div style=\"padding: 24px; color: #333333;\">")
        .append("<p style=\"margin: 0 0 16px 0;\">Salaam ").append(HtmlUtils.htmlEscape(family.getFirstName())).append(",</p>")
        .append("<p style=\"margin: 0 0 16px 0;\">This is a reminder of your ")
        .append(HtmlUtils.htmlEscape(d.getCode() + " contribution for " + y.getLabel())).append(".</p>")
        .append("<table style=\"width: 100%; border-collapse: collapse; font-size: 14px;\">")
        .append("<tr style=\"color: #666666; text-align: right;\"><th style=\"").append(cell).append(" text-align: left;\"></th>")
        .append("<th style=\"").append(cell).append("\">Amount</th><th style=\"").append(cell).append("\">Paid</th>")
        .append("<th style=\"").append(cell).append("\">Balance</th></tr>");
    for (Line l : due.lines()) {
      h.append("<tr style=\"text-align: right;\"><td style=\"").append(cell).append(" text-align: left;\">")
          .append(HtmlUtils.htmlEscape(l.label())).append("</td><td style=\"").append(cell).append("\">").append(usd(l.amount()))
          .append("</td><td style=\"").append(cell).append("\">").append(usd(l.paid()))
          .append("</td><td style=\"").append(cell).append("\">").append(usd(l.balance().max(BigDecimal.ZERO))).append("</td></tr>");
    }
    h.append("</table>")
        .append("<p style=\"margin: 20px 0; font-size: 18px;\"><strong>Balance due: ").append(usd(due.total())).append("</strong></p>");
    if (due.held().signum() > 0) {
      h.append("<p style=\"margin: 0 0 20px 0;\">Post-dated checks we are holding: ").append(usd(due.held()))
          .append("<br><strong>Still to arrange: ").append(usd(due.toArrange())).append("</strong></p>");
    }
    if (howToPay != null) {
      h.append("<div style=\"background: #f5f3ff; border-radius: 8px; padding: 16px; margin: 0 0 20px 0;\">")
          .append("<strong>How to pay</strong><br>")
          .append(HtmlUtils.htmlEscape(howToPay).replace("\n", "<br>")).append("</div>");
    }
    h.append("<p style=\"color: #666666; font-size: 13px; margin: 0;\">").append(CLOSING).append("</p>")
        .append("</div><div style=\"background: #f8f8f8; padding: 16px; text-align: center; ")
        .append("color: #999999; font-size: 12px;\">Anjuman-e-Ezzi, Washington DC</div></div>");
    return h.toString();
  }
}
