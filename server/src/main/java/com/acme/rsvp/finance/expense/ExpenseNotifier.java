package com.acme.rsvp.finance.expense;

import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.util.HtmlUtils;

import com.acme.rsvp.finance.FinanceDepartment;
import com.acme.rsvp.finance.FinanceDepartmentRepository;
import com.acme.rsvp.finance.expense.ExpenseDtos.ReceiptDto;
import com.acme.rsvp.finance.expense.ExpenseLine.Status;
import com.acme.rsvp.model.AccountStatus;
import com.acme.rsvp.model.Person;
import com.acme.rsvp.repository.PersonRepository;
import com.acme.rsvp.service.EmailService;

/**
 * Emails that tell people an expense needs them: a morning summary to each fund's treasurers of
 * the receipts waiting for review, and a note to a shopper whose receipt was sent back.
 *
 * <p>No email here carries an amount, and none is sent, or logged, while email is switched off.
 * A failure to send never affects the expense itself.
 */
@Service
@Transactional(readOnly = true)
public class ExpenseNotifier {

  private static final Logger log = LoggerFactory.getLogger(ExpenseNotifier.class);
  private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.US);
  /** The summary lists this many receipts by name; the rest are counted. */
  private static final int LISTED = 10;

  private final FinanceDepartmentRepository departments;
  private final ReceiptRepository receipts;
  private final ExpenseLineRepository lines;
  private final ReceiptService receiptService;
  private final PersonRepository persons;
  private final EmailService email;
  private final String site;

  public ExpenseNotifier(FinanceDepartmentRepository departments, ReceiptRepository receipts,
      ExpenseLineRepository lines, ReceiptService receiptService, PersonRepository persons, EmailService email,
      @Value("${app.frontend-url:http://localhost:5173}") String frontendUrl) {
    this.departments = departments;
    this.receipts = receipts;
    this.lines = lines;
    this.receiptService = receiptService;
    this.persons = persons;
    this.email = email;
    this.site = frontendUrl.endsWith("/") ? frontendUrl.substring(0, frontendUrl.length() - 1) : frontendUrl;
  }

  /** Every morning at 7, Washington time. Nothing is sent for a fund with nothing waiting. */
  @Scheduled(cron = "${app.expenses.summary-cron:0 0 7 * * *}", zone = "America/New_York")
  public void morningSummary() {
    try {
      int sent = sendDailySummaries();
      if (sent > 0) log.info("Sent {} expense summaries to treasurers", sent);
    } catch (RuntimeException e) {
      log.warn("The expense summary could not be sent: {}", e.getClass().getSimpleName());
    }
  }

  /**
   * To each treasurer of each fund that has receipts waiting for review: how many, which, and how
   * many people are waiting to be paid. Returns the number of emails sent.
   */
  public int sendDailySummaries() {
    if (!email.isEnabled()) return 0;
    int sent = 0;
    for (FinanceDepartment d : departments.findByActiveTrueOrderByNameAsc()) {
      List<ReceiptDto> waiting = receiptService.toDtos(receipts.findWithFundLineInStatus(d.getId(), Status.WAITING));
      if (waiting.isEmpty()) continue;
      long toPay = lines.countPayeesInStatus(d.getId(), Status.APPROVED);
      String fund = shortName(d);
      String link = site + "/admin/finance/" + d.getCode().toLowerCase(Locale.ROOT) + "/expenses";
      int n = waiting.size();
      String subject = fund + ": " + n + (n == 1 ? " receipt is" : " receipts are") + " waiting for your review";

      StringBuilder text = new StringBuilder("Salaam,\n\n").append(n)
          .append(n == 1 ? " receipt is" : " receipts are").append(" waiting for review in ").append(fund)
          .append(" expenses, oldest first:\n\n");
      StringBuilder html = new StringBuilder("<p>Salaam,</p><p><strong>").append(n)
          .append(n == 1 ? " receipt is" : " receipts are").append("</strong> waiting for review in ")
          .append(HtmlUtils.htmlEscape(fund)).append(" expenses, oldest first:</p><ul>");
      for (ReceiptDto r : waiting.subList(0, Math.min(LISTED, n))) {
        String row = (r.shopperName() == null ? "A shopper" : r.shopperName()) + ", " + r.storeName() + ", "
            + DAY.format(r.purchasedOn());
        text.append("  - ").append(row).append('\n');
        html.append("<li>").append(HtmlUtils.htmlEscape(row)).append("</li>");
      }
      if (n > LISTED) {
        text.append("  and ").append(n - LISTED).append(" more\n");
        html.append("<li>and ").append(n - LISTED).append(" more</li>");
      }
      html.append("</ul>");
      if (toPay > 0) {
        String owed = toPay + (toPay == 1 ? " person is" : " people are") + " also waiting to be paid.";
        text.append('\n').append(owed).append('\n');
        html.append("<p>").append(owed).append("</p>");
      }
      text.append("\nOpen them here: ").append(link)
          .append("\n\nThis summary is sent each morning while something is waiting.\n\nAnjuman-e-Ezzi, Washington DC");
      html.append("<p><a href=\"").append(link).append("\">Open the receipts to review</a></p>")
          .append("<p style=\"color:#777\">This summary is sent each morning while something is waiting.</p>")
          .append("<p>Anjuman-e-Ezzi, Washington DC</p>");

      for (Person treasurer : persons.findByRole(d.getCollectRole())) {
        if (treasurer.getAccountStatus() != AccountStatus.ACTIVE || isBlank(treasurer.getEmail())) continue;
        if (email.sendPrivate(treasurer.getEmail().trim(), subject, html.toString(), text.toString())) sent++;
      }
    }
    return sent;
  }

  /**
   * Tells the shopper that parts of their receipt were sent back, with the reason, so they know to
   * fix it. Never throws: a failed email must not undo the treasurer's action.
   */
  public boolean receiptSentBack(Long receiptId, String deptCode, String reason) {
    try {
      if (!email.isEnabled()) return false;
      Receipt r = receipts.findById(receiptId).orElse(null);
      if (r == null || r.isFundPaid()) return false;
      Person shopper = persons.findById(r.getSubmittedBy()).orElse(null);
      if (shopper == null || isBlank(shopper.getEmail())) return false;
      FinanceDepartment d = departments.findByCode(deptCode.toUpperCase(Locale.ROOT)).orElse(null);
      String fund = d == null ? "The" : shortName(d);
      String link = site + "/expenses";
      String what = "your receipt from " + r.getStoreName() + " of " + DAY.format(r.getPurchasedOn());
      String text = "Salaam " + shopper.getFirstName() + ",\n\nThe " + fund + " treasurer sent back " + what
          + ".\n\nReason: " + reason.trim() + "\n\nPlease fix it and send it again: " + link
          + "\n\nAnjuman-e-Ezzi, Washington DC";
      String html = "<p>Salaam " + HtmlUtils.htmlEscape(shopper.getFirstName()) + ",</p><p>The "
          + HtmlUtils.htmlEscape(fund) + " treasurer sent back " + HtmlUtils.htmlEscape(what) + ".</p><p><strong>Reason:</strong> "
          + HtmlUtils.htmlEscape(reason.trim()) + "</p><p><a href=\"" + link + "\">Fix it and send it again</a></p>"
          + "<p>Anjuman-e-Ezzi, Washington DC</p>";
      return email.sendPrivate(shopper.getEmail().trim(), fund + ": a receipt was sent back to you", html, text);
    } catch (RuntimeException e) {
      log.warn("Could not email that receipt {} was sent back: {}", receiptId, e.getClass().getSimpleName());
      return false;
    }
  }

  private static String shortName(FinanceDepartment d) {
    return Objects.equals(d.getCode(), "FMB") ? "FMB" : Objects.equals(d.getCode(), "NIYAZ") ? "Niyaz" : d.getName();
  }

  private static boolean isBlank(String s) {
    return s == null || s.isBlank();
  }
}
