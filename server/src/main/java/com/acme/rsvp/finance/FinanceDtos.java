package com.acme.rsvp.finance;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public final class FinanceDtos {
  private FinanceDtos() {}

  /**
   * hasIncome: the fund keeps pledges and collection. canSeeIncome: this person may open them.
   * recordsEmail: where a copy of each payment record goes (null: nowhere). emailOn: the site can send email.
   */
  public record DepartmentDto(String code, String name, boolean canPledge, boolean canCollect, boolean canManage,
      boolean hasIncome, boolean canSeeIncome, boolean canReviewExpenses, boolean canChargeExpenses,
      boolean canSetupExpenses, String recordsEmail, boolean emailOn) {}

  /** Blank clears it. */
  public record RecordsEmailRequest(@jakarta.validation.constraints.Email @Size(max = 255) String email) {}

  public record YearDto(Long id, String label, LocalDate startsOn, LocalDate endsOn,
      BigDecimal firstUnitRate, BigDecimal multiUnitRate, String status) {}

  public record SaveYearRequest(
      @NotBlank @Size(max = 30) String label,
      @NotNull LocalDate startsOn,
      @NotNull LocalDate endsOn,
      @NotNull @DecimalMin("0") BigDecimal firstUnitRate,
      @NotNull @DecimalMin("0") BigDecimal multiUnitRate) {}

  public record PledgeDto(BigDecimal units, BigDecimal calculatedAmount, BigDecimal amount,
      String overrideReason, String note, LocalDate pledgedOn, boolean imported) {}

  /**
   * One head of family for a year. balance is takhmeen plus Zabihat less what has been paid; a
   * negative balance is a credit. status is NOT_DONE (no takhmeen yet), UNPAID, PART_PAID or PAID.
   * checksHeld is post-dated checks held towards takhmeen and Zabihat; it is not taken off the balance.
   */
  public record FamilyRow(Long personId, String itsNumber, String name, boolean active,
      PledgeDto lastYearTakhmeen, PledgeDto takhmeen, PledgeDto zabihat,
      BigDecimal takhmeenPaid, BigDecimal zabihatPaid, BigDecimal balance, String status, BigDecimal checksHeld) {}

  /** outstanding adds up balances still due; credits are not taken off it. */
  public record Totals(int families, int done, BigDecimal takhmeenTotal, BigDecimal zabihatTotal,
      BigDecimal collected, BigDecimal outstanding, BigDecimal checksHeld) {}

  public record FamiliesResponse(YearDto year, String previousYearLabel, Totals totals, List<FamilyRow> families) {}

  public record SavePledgeRequest(
      @DecimalMin("0") BigDecimal units,
      @NotNull @DecimalMin("0") BigDecimal amount,
      @Size(max = 255) String overrideReason,
      @Size(max = 500) String note) {}

  /** paidAmount and zabihatPaid are what the sheet shows as received so far. */
  public record ImportRow(String itsNumber, BigDecimal units, BigDecimal amount, BigDecimal zabihatAmount, String note,
      BigDecimal paidAmount, BigDecimal zabihatPaid, String paymentMethod) {}

  public record ImportRequest(@NotNull List<ImportRow> rows) {}

  public record ImportResult(int takhmeenSaved, int zabihatSaved, int skippedHandEntered, List<String> unknownIts,
      int paymentsSaved, int paymentsSkipped) {}

  /* ------------------------------------------------------------------ collection */

  public record PaymentDto(Long id, Long personId, String payer, String kind, Long contributionId, String contributionName,
      LocalDate paidOn, String method, String reference, BigDecimal amount, String note, boolean imported,
      String recordedBy, OffsetDateTime recordedAt, boolean voided, String voidReason, String voidedBy,
      boolean fromCheck) {}

  /** One part of a payment: how much of it goes to takhmeen, Zabihat, or a named contribution. */
  public record PaymentLine(
      @NotBlank String kind,
      Long contributionId,
      @NotNull @DecimalMin("0.01") BigDecimal amount) {}

  /** One check or transfer. It can be split over several lines, which then share the reference. */
  public record RecordPaymentRequest(
      Long personId,
      @Size(max = 150) String payerName,
      @NotNull LocalDate paidOn,
      @NotBlank String method,
      @Size(max = 100) String reference,
      @Size(max = 500) String note,
      @NotEmpty @Valid List<PaymentLine> lines) {}

  public record VoidRequest(@NotBlank @Size(max = 255) String reason) {}

  public record ContributionTypeDto(Long id, String code, String name, BigDecimal suggestedAmount) {}

  public record ContributionDto(Long id, Long typeId, String typeName, Long personId, String itsNumber, String name,
      LocalDate forDate, BigDecimal amount, BigDecimal paid, BigDecimal balance, String status, String note,
      List<PaymentDto> payments) {}

  public record SaveContributionRequest(
      @NotNull Long typeId,
      Long personId,
      @Size(max = 150) String payerName,
      @NotNull LocalDate forDate,
      @NotNull @DecimalMin("0") BigDecimal amount,
      @Size(max = 500) String note) {}

  /** Everything recorded for one family in a year. */
  public record FamilyAccount(YearDto year, Long personId, String itsNumber, String name,
      PledgeDto takhmeen, PledgeDto zabihat, BigDecimal takhmeenPaid, BigDecimal zabihatPaid,
      BigDecimal takhmeenBalance, BigDecimal zabihatBalance, String status,
      List<PaymentDto> payments, List<ContributionDto> contributions, List<CheckDto> checks) {}

  /** pledged, collected, and what is still due (credits are not taken off it). */
  public record Position(BigDecimal pledged, BigDecimal collected, BigDecimal outstanding) {}

  public record MethodTotal(String method, int count, BigDecimal amount) {}

  public record StatusCount(String status, int families) {}

  public record Summary(YearDto year, int families, Position takhmeen, Position zabihat, Position other, Position total,
      List<StatusCount> statuses, List<MethodTotal> byMethod) {}

  /* ------------------------------------------------------------------ post-dated checks */

  /** status is HELD, DEPOSITED, RETURNED or CANCELLED. closeReason is set for the last two. */
  public record CheckDto(Long id, Long personId, String itsNumber, String name, String kind, Long contributionId,
      String contributionName, LocalDate checkDate, String checkNumber, BigDecimal amount, String note, String status,
      LocalDate depositedOn, String closeReason, String recordedBy, OffsetDateTime recordedAt) {}

  public record CheckLine(
      @NotNull LocalDate checkDate,
      @Size(max = 50) String checkNumber,
      @NotNull @DecimalMin("0.01") BigDecimal amount) {}

  /** The checks one family handed over, all towards the same thing. */
  public record SaveChecksRequest(
      @NotNull Long personId,
      @NotBlank String kind,
      Long contributionId,
      @Size(max = 500) String note,
      @NotEmpty @Valid List<CheckLine> checks) {}

  public record DepositChecksRequest(@NotEmpty List<Long> ids, LocalDate depositedOn) {}

  public record OptionalReason(@Size(max = 200) String reason) {}

  /** Held checks whose date has come. */
  public record ChecksDue(int count, BigDecimal amount) {}

  /* ------------------------------------------------------------------ reminders */

  /** One family with a balance due. due covers takhmeen, Zabihat and that family's one-off contributions. */
  public record ReminderRow(Long personId, String itsNumber, String name, String email, BigDecimal due,
      OffsetDateTime lastRemindedAt, int timesReminded, BigDecimal checksHeld) {}

  public record ReminderPreview(YearDto year, boolean emailReady, String howToPay, List<ReminderRow> families) {}

  public record SendRemindersRequest(@NotEmpty List<Long> personIds, @Size(max = 1000) String howToPay) {}

  public record SendRemindersResult(int sent, List<String> failed, int skipped) {}

  public record AuditDto(Long id, String entity, Long entityId, String action, String before, String after,
      String actor, OffsetDateTime at) {}
}
