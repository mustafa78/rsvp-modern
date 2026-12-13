package com.acme.rsvp.finance;

import java.time.LocalDate;
import java.util.List;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.acme.rsvp.finance.FinanceDtos.CheckDto;
import com.acme.rsvp.finance.FinanceDtos.ChecksDue;
import com.acme.rsvp.finance.FinanceDtos.ContributionDto;
import com.acme.rsvp.finance.FinanceDtos.ContributionTypeDto;
import com.acme.rsvp.finance.FinanceDtos.DepositChecksRequest;
import com.acme.rsvp.finance.FinanceDtos.FamilyAccount;
import com.acme.rsvp.finance.FinanceDtos.OptionalReason;
import com.acme.rsvp.finance.FinanceDtos.PaymentDto;
import com.acme.rsvp.finance.FinanceDtos.RecordPaymentRequest;
import com.acme.rsvp.finance.FinanceDtos.ReminderPreview;
import com.acme.rsvp.finance.FinanceDtos.SaveChecksRequest;
import com.acme.rsvp.finance.FinanceDtos.SaveContributionRequest;
import com.acme.rsvp.finance.FinanceDtos.SendRemindersRequest;
import com.acme.rsvp.finance.FinanceDtos.SendRemindersResult;
import com.acme.rsvp.finance.FinanceDtos.Summary;
import com.acme.rsvp.finance.FinanceDtos.VoidRequest;
import com.acme.rsvp.model.Person;

import jakarta.validation.Valid;

/** Collection API: payments, one-off contributions, a family's account and the summary. */
@RestController
@RequestMapping("/api/finance")
public class FinanceCollectionController {

  private final FinanceCollectionService collection;

  private final FinanceReminderService reminders;

  private final FinanceCheckService checks;

  public FinanceCollectionController(FinanceCollectionService collection, FinanceReminderService reminders,
      FinanceCheckService checks) {
    this.collection = collection;
    this.reminders = reminders;
    this.checks = checks;
  }

  @GetMapping("/{dept}/years/{yearId}/families/{personId}")
  public FamilyAccount account(@AuthenticationPrincipal Person actor, @PathVariable String dept,
      @PathVariable Long yearId, @PathVariable Long personId) {
    return collection.account(actor, dept, yearId, personId);
  }

  @PostMapping("/{dept}/years/{yearId}/payments")
  public List<PaymentDto> recordPayment(@AuthenticationPrincipal Person actor, @PathVariable String dept,
      @PathVariable Long yearId, @Valid @RequestBody RecordPaymentRequest req) {
    return collection.recordPayment(actor, dept, yearId, req);
  }

  @PostMapping("/{dept}/payments/{paymentId}/void")
  public PaymentDto voidPayment(@AuthenticationPrincipal Person actor, @PathVariable String dept,
      @PathVariable Long paymentId, @Valid @RequestBody VoidRequest req) {
    return collection.voidPayment(actor, dept, paymentId, req.reason());
  }

  @GetMapping("/{dept}/contribution-types")
  public List<ContributionTypeDto> contributionTypes(@AuthenticationPrincipal Person actor, @PathVariable String dept) {
    return collection.contributionTypes(actor, dept);
  }

  @GetMapping("/{dept}/years/{yearId}/contributions")
  public List<ContributionDto> contributions(@AuthenticationPrincipal Person actor, @PathVariable String dept,
      @PathVariable Long yearId) {
    return collection.contributions(actor, dept, yearId);
  }

  @PostMapping("/{dept}/years/{yearId}/contributions")
  public ContributionDto createContribution(@AuthenticationPrincipal Person actor, @PathVariable String dept,
      @PathVariable Long yearId, @Valid @RequestBody SaveContributionRequest req) {
    return collection.createContribution(actor, dept, yearId, req);
  }

  @PutMapping("/{dept}/contributions/{contributionId}")
  public ContributionDto updateContribution(@AuthenticationPrincipal Person actor, @PathVariable String dept,
      @PathVariable Long contributionId, @Valid @RequestBody SaveContributionRequest req) {
    return collection.updateContribution(actor, dept, contributionId, req);
  }

  @DeleteMapping("/{dept}/contributions/{contributionId}")
  public void deleteContribution(@AuthenticationPrincipal Person actor, @PathVariable String dept,
      @PathVariable Long contributionId) {
    collection.deleteContribution(actor, dept, contributionId);
  }

  @GetMapping("/{dept}/years/{yearId}/reminders/preview")
  public ReminderPreview reminderPreview(@AuthenticationPrincipal Person actor, @PathVariable String dept,
      @PathVariable Long yearId) {
    return reminders.preview(actor, dept, yearId);
  }

  @PostMapping("/{dept}/years/{yearId}/reminders/send")
  public SendRemindersResult sendReminders(@AuthenticationPrincipal Person actor, @PathVariable String dept,
      @PathVariable Long yearId, @Valid @RequestBody SendRemindersRequest req) {
    return reminders.send(actor, dept, yearId, req);
  }

  @GetMapping("/{dept}/years/{yearId}/summary")
  public Summary summary(@AuthenticationPrincipal Person actor, @PathVariable String dept, @PathVariable Long yearId) {
    return collection.summary(actor, dept, yearId);
  }

  /* ------------------------------------------------------------------ post-dated checks */

  @GetMapping("/{dept}/years/{yearId}/checks")
  public List<CheckDto> checks(@AuthenticationPrincipal Person actor, @PathVariable String dept, @PathVariable Long yearId) {
    return checks.list(actor, dept, yearId);
  }

  @PostMapping("/{dept}/years/{yearId}/checks")
  public List<CheckDto> recordChecks(@AuthenticationPrincipal Person actor, @PathVariable String dept,
      @PathVariable Long yearId, @Valid @RequestBody SaveChecksRequest req) {
    return checks.record(actor, dept, yearId, req);
  }

  /** on is today where the caller is, as yyyy-mm-dd. */
  @GetMapping("/{dept}/checks/due")
  public ChecksDue checksDue(@AuthenticationPrincipal Person actor, @PathVariable String dept,
      @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate on) {
    return checks.due(actor, dept, on);
  }

  @PostMapping("/{dept}/checks/deposit")
  public List<CheckDto> depositChecks(@AuthenticationPrincipal Person actor, @PathVariable String dept,
      @Valid @RequestBody DepositChecksRequest req) {
    return checks.deposit(actor, dept, req);
  }

  @PostMapping("/{dept}/checks/{checkId}/return")
  public CheckDto returnCheck(@AuthenticationPrincipal Person actor, @PathVariable String dept,
      @PathVariable Long checkId, @Valid @RequestBody OptionalReason req) {
    return checks.returned(actor, dept, checkId, req.reason());
  }

  @PostMapping("/{dept}/checks/{checkId}/reopen")
  public CheckDto reopenCheck(@AuthenticationPrincipal Person actor, @PathVariable String dept, @PathVariable Long checkId) {
    return checks.reopen(actor, dept, checkId);
  }

  @PostMapping("/{dept}/checks/{checkId}/cancel")
  public CheckDto cancelCheck(@AuthenticationPrincipal Person actor, @PathVariable String dept,
      @PathVariable Long checkId, @Valid @RequestBody VoidRequest req) {
    return checks.cancel(actor, dept, checkId, req.reason());
  }
}
