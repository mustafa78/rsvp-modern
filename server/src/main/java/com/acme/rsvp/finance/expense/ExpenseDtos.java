package com.acme.rsvp.finance.expense;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** Request and response shapes for the expense endpoints under /api/finance and /api/expenses. */
public final class ExpenseDtos {
  private ExpenseDtos() {}

  /** `system`: has a system code. `other`: the one that needs a description. `uses`: expense lines using it. */
  public record CategoryDto(Long id, String name, boolean active, boolean system, boolean other, long uses) {}

  /** `active` null leaves it as it is (a new category starts active). */
  public record SaveCategoryRequest(@NotBlank @Size(max = 60) String name, Boolean active) {}

  /* ---------------------------------------------------------------- receipts */

  /**
   * One part of a receipt. `fundCode` is required when `eventId` is null; with an event the fund
   * follows the event type (THAALI to FMB, NIYAZ to NIYAZ).
   */
  public record PartRequest(String fundCode, Long eventId, @NotNull Long categoryId,
      @Size(max = 200) String description, @NotNull BigDecimal amount) {}

  /**
   * A new receipt, or the fixed version of one. A store comes from `storeId` or a typed `storeName`.
   * `keepFileIds` (on a change) names the files already on the receipt to keep; null keeps them all.
   * `noFileReason`: why there is no photo or PDF; required when the receipt has none, ignored otherwise.
   */
  public record SaveReceiptRequest(Long storeId, @Size(max = 100) String storeName, @NotNull LocalDate purchasedOn,
      @NotNull BigDecimal total, @Size(max = 500) String note, boolean noRepayment,
      @NotEmpty List<@Valid PartRequest> parts, List<Long> keepFileIds,
      @Size(max = 300) String noFileReason) {}

  /**
   * `paidOn`: the payout's date once the line is PAID, and `payoutId` the payment, for its record.
   * `declinedReason`: why a DECLINED line was not approved.
   */
  public record LineDto(Long id, String fundCode, String fundName, Long eventId, String eventLabel,
      boolean eventCancelled, Long categoryId, String categoryName, String description, BigDecimal amount,
      String status, String sentBackReason, LocalDate paidOn, String declinedReason, Long payoutId) {}

  /** One part as the shopper claimed it, before a treasurer changed the split. `forLabel` null: the fund in general. */
  public record ClaimLineDto(String fundCode, String fundName, String forLabel, String categoryName,
      String description, BigDecimal amount) {}

  public record FileDto(Long id, String contentType, long sizeBytes) {}

  /**
   * `locked`: a line is APPROVED, SETTLED or PAID, so only sent-back parts may change.
   * `noFileReason`: why it has no photo or PDF, when it has none and the submitter said why.
   * `shopperClaim`: the parts as the shopper claimed them, when a treasurer has since changed the split; else null.
   */
  public record ReceiptDto(Long id, Long shopperId, String shopperName, String storeName, LocalDate purchasedOn,
      BigDecimal total, String note, boolean noRepayment, boolean fundPaid, boolean locked,
      List<LineDto> lines, List<FileDto> files, Instant createdAt, String noFileReason,
      List<ClaimLineDto> shopperClaim) {}

  /** A shopper's own receipts. `open`: any line not yet PAID or SETTLED. `waiting`/`approved`: owed to them. */
  public record MineDto(BigDecimal waiting, BigDecimal approved, List<ReceiptDto> open, List<ReceiptDto> done) {}

  /** What the "Add a receipt" form offers. */
  public record OptionsDto(List<StoreOption> stores, List<FundOption> funds, List<EventOption> events) {}

  /**
   * What a fund's own expense forms offer its treasurer: stores, this fund's categories (as in
   * FundOption) and only this fund's kind of event.
   */
  public record FundOptionsDto(List<StoreOption> stores, List<CategoryDto> categories, List<EventOption> events) {}

  public record StoreOption(Long id, String name) {}

  /** `categories`: active, never CATERING or CLEANING, most used first. */
  public record FundOption(String code, String name, List<CategoryDto> categories) {}

  public record EventOption(Long id, String type, String label, LocalDate date, boolean cancelled, String fundCode) {}

  /* ---------------------------------------------------------------- treasurer review */

  /**
   * A receipt as one fund's treasurer sees it. `receipt.lines` holds every line; the screen greys
   * those whose fundCode is another fund. `fundShare`: the sum of this fund's lines.
   */
  public record ReviewReceiptDto(ReceiptDto receipt, BigDecimal fundShare, boolean hasOtherFunds) {}

  /** The treasurer's new split of this fund's waiting share. */
  public record ResplitRequest(@NotEmpty List<@Valid PartRequest> parts) {}

  /**
   * `useOpenYear`: count the lines in the fund's open year when no open year covers their date.
   * `lineIds`: the fund's waiting lines the treasurer was shown; refused when they are no longer
   * exactly the waiting lines. `adjustments`: lines approved for less than was claimed (0 approves
   * none of it); the rest of each is not approved, for `declineReason`, required when there is any.
   */
  public record ApproveRequest(boolean useOpenYear, @NotEmpty List<@NotNull Long> lineIds,
      List<@Valid @NotNull Adjustment> adjustments, @Size(max = 300) String declineReason) {}

  public record Adjustment(@NotNull Long lineId, @NotNull BigDecimal approvedAmount) {}

  /**
   * `wrongShare`: the split between funds is wrong, so every part not yet paid goes back too.
   * `lineIds`: as for approval.
   */
  public record SendBackRequest(@NotBlank @Size(max = 300) String reason, boolean wrongShare,
      @NotEmpty List<@NotNull Long> lineIds) {}

  /* ---------------------------------------------------------------- paying, lists and counts */

  /** Everything one person is owed by the fund. `oldest`: the earliest expense date among the lines. */
  public record PayeeDto(Long personId, String name, BigDecimal total, int receiptCount, LocalDate oldest,
      List<ExpenseRowDto> lines) {}

  /** One expense line as the fund's lists show it. `paidOn`: the payout's date once PAID. */
  public record ExpenseRowDto(Long lineId, Long receiptId, String shopperName, String storeName, LocalDate expenseDate,
      String eventLabel, String categoryName, String description, BigDecimal amount, String status,
      String yearLabel, LocalDate paidOn, boolean noRepayment, boolean fundPaid) {}

  /** `method`: CHECK, ZELLE or CASH. */
  public record PayoutRequest(@NotNull Long payeePersonId, @NotEmpty List<Long> lineIds, @NotNull LocalDate paidOn,
      @NotNull String method, @Size(max = 100) String reference) {}

  /** `recordEmailedAt`: when the payment record was last emailed; null when it has not been. */
  public record PayoutDto(Long id, String payeeName, LocalDate paidOn, String method, String reference,
      BigDecimal amount, boolean voided, String voidReason, Instant recordEmailedAt) {}

  public record VoidRequest(@NotBlank @Size(max = 300) String reason) {}

  /** `toReview`: receipts with a line of this fund waiting. `toPay`: people this fund owes. */
  public record CountsDto(long toReview, long toPay) {}

  /**
   * An expense the fund paid directly, recorded by its treasurer. Every part must be in the fund.
   * `useOpenYear`: as for approval.
   */
  public record FundPaidRequest(Long storeId, @Size(max = 100) String storeName, @NotNull LocalDate purchasedOn,
      @NotNull BigDecimal total, @Size(max = 500) String note, boolean useOpenYear,
      @NotEmpty List<@Valid PartRequest> parts) {}
}
