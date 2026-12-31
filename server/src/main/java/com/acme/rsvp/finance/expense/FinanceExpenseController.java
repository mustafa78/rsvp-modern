package com.acme.rsvp.finance.expense;

import java.util.List;

import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import com.acme.rsvp.finance.expense.ExpenseDtos.ApproveRequest;
import com.acme.rsvp.finance.expense.ExpenseDtos.CategoryDto;
import com.acme.rsvp.finance.expense.ExpenseDtos.CountsDto;
import com.acme.rsvp.finance.expense.ExpenseDtos.ExpenseRowDto;
import com.acme.rsvp.finance.expense.ExpenseDtos.FundOptionsDto;
import com.acme.rsvp.finance.expense.ExpenseDtos.FundPaidRequest;
import com.acme.rsvp.finance.expense.ExpenseDtos.PayeeDto;
import com.acme.rsvp.finance.expense.ExpenseDtos.PayoutDto;
import com.acme.rsvp.finance.expense.ExpenseDtos.PayoutRequest;
import com.acme.rsvp.finance.expense.ExpenseDtos.ReceiptDto;
import com.acme.rsvp.finance.expense.ExpenseDtos.ResplitRequest;
import com.acme.rsvp.finance.expense.ExpenseDtos.ReviewReceiptDto;
import com.acme.rsvp.finance.expense.ExpenseDtos.SaveCategoryRequest;
import com.acme.rsvp.finance.expense.ExpenseDtos.SendBackRequest;
import com.acme.rsvp.finance.expense.ExpenseDtos.VoidRequest;
import com.acme.rsvp.model.Person;

import jakarta.validation.Valid;

/** Expense screens of the finance API. Same URL rule as FinanceController; each service checks the fund. */
@RestController
@RequestMapping("/api/finance")
public class FinanceExpenseController {

  private final ExpenseCategoryService categories;
  private final ExpenseReviewService review;
  private final PayoutService payouts;
  private final ReceiptService receipts;
  private final PaymentRecordService records;
  private final ExpenseNotifier notifier;

  public FinanceExpenseController(ExpenseCategoryService categories, ExpenseReviewService review,
      PayoutService payouts, ReceiptService receipts, PaymentRecordService records, ExpenseNotifier notifier) {
    this.notifier = notifier;
    this.records = records;
    this.categories = categories;
    this.review = review;
    this.payouts = payouts;
    this.receipts = receipts;
  }

  @GetMapping("/{dept}/expense-categories")
  public List<CategoryDto> categories(@AuthenticationPrincipal Person actor, @PathVariable String dept) {
    return categories.list(actor, dept);
  }

  @PostMapping("/{dept}/expense-categories")
  public CategoryDto createCategory(@AuthenticationPrincipal Person actor, @PathVariable String dept,
      @Valid @RequestBody SaveCategoryRequest req) {
    return categories.create(actor, dept, req);
  }

  @PutMapping("/{dept}/expense-categories/{id}")
  public CategoryDto updateCategory(@AuthenticationPrincipal Person actor, @PathVariable String dept,
      @PathVariable Long id, @Valid @RequestBody SaveCategoryRequest req) {
    return categories.update(actor, dept, id, req);
  }

  @DeleteMapping("/{dept}/expense-categories/{id}")
  public ResponseEntity<Void> deleteCategory(@AuthenticationPrincipal Person actor, @PathVariable String dept,
      @PathVariable Long id) {
    categories.delete(actor, dept, id);
    return ResponseEntity.noContent().build();
  }

  /** Stores, this fund's categories and recent events of this fund, for the treasurer's forms. */
  @GetMapping("/{dept}/expenses/options")
  public FundOptionsDto options(@AuthenticationPrincipal Person actor, @PathVariable String dept,
      @RequestParam(defaultValue = "false") boolean older) {
    return receipts.fundOptions(actor, dept, older);
  }

  /* ---------------------------------------------------------------- treasurer review */

  @GetMapping("/{dept}/expenses/review")
  public List<ReviewReceiptDto> reviewQueue(@AuthenticationPrincipal Person actor, @PathVariable String dept) {
    return review.queue(actor, dept);
  }

  @GetMapping("/{dept}/expenses/receipts/{id}")
  public ReviewReceiptDto receipt(@AuthenticationPrincipal Person actor, @PathVariable String dept,
      @PathVariable Long id) {
    return review.get(actor, dept, id);
  }

  @PutMapping("/{dept}/expenses/receipts/{id}/lines")
  public ReviewReceiptDto resplit(@AuthenticationPrincipal Person actor, @PathVariable String dept,
      @PathVariable Long id, @Valid @RequestBody ResplitRequest req) {
    return review.resplit(actor, dept, id, req);
  }

  /** The body names the waiting lines the treasurer was shown, so it is required. */
  @PostMapping("/{dept}/expenses/receipts/{id}/approve")
  public ReviewReceiptDto approve(@AuthenticationPrincipal Person actor, @PathVariable String dept,
      @PathVariable Long id, @Valid @RequestBody ApproveRequest req) {
    return review.approve(actor, dept, id, req);
  }

  @PostMapping("/{dept}/expenses/receipts/{id}/send-back")
  public ReviewReceiptDto sendBack(@AuthenticationPrincipal Person actor, @PathVariable String dept,
      @PathVariable Long id, @Valid @RequestBody SendBackRequest req) {
    ReviewReceiptDto sent = review.sendBack(actor, dept, id, req);
    // After it is saved, and never able to undo it: the shopper is told, with the reason.
    notifier.receiptSentBack(id, dept, req.reason());
    return sent;
  }

  @PostMapping("/{dept}/expenses/receipts/{id}/reopen")
  public ReviewReceiptDto reopen(@AuthenticationPrincipal Person actor, @PathVariable String dept,
      @PathVariable Long id) {
    return review.reopen(actor, dept, id);
  }

  /* ---------------------------------------------------------------- paying, lists and counts */

  @GetMapping("/{dept}/expenses")
  public List<ExpenseRowDto> expenses(@AuthenticationPrincipal Person actor, @PathVariable String dept,
      @RequestParam(required = false) Long yearId, @RequestParam(required = false) String status,
      @RequestParam(required = false) Long categoryId, @RequestParam(required = false) String q) {
    return payouts.list(actor, dept, yearId, status, categoryId, q);
  }

  @GetMapping("/{dept}/expenses/counts")
  public CountsDto counts(@AuthenticationPrincipal Person actor, @PathVariable String dept) {
    return payouts.counts(actor, dept);
  }

  @GetMapping("/{dept}/expenses/to-pay")
  public List<PayeeDto> toPay(@AuthenticationPrincipal Person actor, @PathVariable String dept) {
    return payouts.toPay(actor, dept);
  }

  @GetMapping("/{dept}/expenses/payouts")
  public List<PayoutDto> payouts(@AuthenticationPrincipal Person actor, @PathVariable String dept,
      @RequestParam(required = false) Long yearId) {
    return payouts.payouts(actor, dept, yearId);
  }

  @PostMapping("/{dept}/expenses/payouts")
  public PayoutDto pay(@AuthenticationPrincipal Person actor, @PathVariable String dept,
      @Valid @RequestBody PayoutRequest req) {
    PayoutDto paid = payouts.pay(actor, dept, req);
    // After the payment is saved, and never able to undo it: the record goes to the person paid
    // and the fund's records mailbox. The answer says whether it was sent.
    return records.emailRecord(paid.id()) ? payouts.payout(actor, dept, paid.id()) : paid;
  }

  /** The payment's record as a PDF: what was paid, and the receipts. */
  @GetMapping("/{dept}/expenses/payouts/{id}/record")
  public ResponseEntity<byte[]> record(@AuthenticationPrincipal Person actor, @PathVariable String dept,
      @PathVariable Long id) {
    return pdf(records.forFund(actor, dept, id));
  }

  /** Emails the record, for the first time or again. */
  @PostMapping("/{dept}/expenses/payouts/{id}/email")
  public PayoutDto emailRecord(@AuthenticationPrincipal Person actor, @PathVariable String dept,
      @PathVariable Long id) {
    return records.send(actor, dept, id);
  }

  static ResponseEntity<byte[]> pdf(PaymentRecordService.RecordFile f) {
    return ResponseEntity.ok()
        .contentType(MediaType.APPLICATION_PDF)
        .cacheControl(CacheControl.noStore())
        .header(HttpHeaders.CONTENT_DISPOSITION,
            ContentDisposition.attachment().filename(f.fileName()).build().toString())
        .body(f.bytes());
  }

  @PostMapping("/{dept}/expenses/payouts/{id}/void")
  public PayoutDto voidPayout(@AuthenticationPrincipal Person actor, @PathVariable String dept,
      @PathVariable Long id, @Valid @RequestBody VoidRequest req) {
    PayoutDto voided = payouts.voidPayout(actor, dept, id, req);
    records.emailVoided(voided.id());
    return voided;
  }

  /**
   * An expense paid directly from the fund. Same multipart shape as a shopper's receipt; the parts
   * are optional so that the service refuses someone who may not record one before their upload is
   * looked at.
   */
  @PostMapping("/{dept}/expenses/fund-paid")
  public ReceiptDto fundPaid(@AuthenticationPrincipal Person actor, @PathVariable String dept,
      @Valid @RequestPart(value = "data", required = false) FundPaidRequest data,
      @RequestPart(value = "files", required = false) List<MultipartFile> files) {
    return payouts.fundPaid(actor, dept, data, files);
  }
}
