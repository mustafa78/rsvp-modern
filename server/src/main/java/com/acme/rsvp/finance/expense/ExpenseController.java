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
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import com.acme.rsvp.finance.expense.ExpenseDtos.MineDto;
import com.acme.rsvp.finance.expense.ExpenseDtos.OptionsDto;
import com.acme.rsvp.finance.expense.ExpenseDtos.ReceiptDto;
import com.acme.rsvp.finance.expense.ExpenseDtos.SaveReceiptRequest;
import com.acme.rsvp.finance.expense.ReceiptService.FileContent;
import com.acme.rsvp.model.Person;

import jakarta.validation.Valid;

/**
 * Shoppers' own receipts and the shopping lead's team view. The URL rule lets shoppers, the lead and
 * the Super Admin in; ReceiptService decides each endpoint. Not under /api/finance, so the
 * "changed your password" rule does not apply.
 *
 * <p>The multipart parts are optional here so that the service, not the argument parser, answers
 * first: someone who may not submit is refused before their upload is looked at.
 */
@RestController
@RequestMapping("/api/expenses")
public class ExpenseController {

  private final ReceiptService receipts;
  private final PaymentRecordService records;

  public ExpenseController(ReceiptService receipts, PaymentRecordService records) {
    this.records = records;
    this.receipts = receipts;
  }

  @GetMapping("/options")
  public OptionsDto options(@AuthenticationPrincipal Person actor,
      @RequestParam(defaultValue = "false") boolean older) {
    return receipts.options(actor, older);
  }

  @GetMapping("/mine")
  public MineDto mine(@AuthenticationPrincipal Person actor) {
    return receipts.mine(actor);
  }

  @PostMapping("/receipts")
  public ReceiptDto submit(@AuthenticationPrincipal Person actor,
      @Valid @RequestPart(value = "data", required = false) SaveReceiptRequest data,
      @RequestPart(value = "files", required = false) List<MultipartFile> files) {
    return receipts.submit(actor, data, files);
  }

  @PutMapping("/receipts/{id}")
  public ReceiptDto update(@AuthenticationPrincipal Person actor, @PathVariable Long id,
      @Valid @RequestPart(value = "data", required = false) SaveReceiptRequest data,
      @RequestPart(value = "files", required = false) List<MultipartFile> files) {
    return receipts.update(actor, id, data, files);
  }

  @DeleteMapping("/receipts/{id}")
  public ResponseEntity<Void> withdraw(@AuthenticationPrincipal Person actor, @PathVariable Long id) {
    receipts.withdraw(actor, id);
    return ResponseEntity.noContent().build();
  }

  @GetMapping("/team")
  public List<ReceiptDto> team(@AuthenticationPrincipal Person actor,
      @RequestParam(required = false) String status, @RequestParam(required = false) Long shopperId) {
    return receipts.team(actor, status, shopperId);
  }

  /** The record of a payment made to the caller, as a PDF. */
  @GetMapping("/payouts/{id}/record")
  public ResponseEntity<byte[]> paymentRecord(@AuthenticationPrincipal Person actor, @PathVariable Long id) {
    return FinanceExpenseController.pdf(records.forPayee(actor, id));
  }

  @GetMapping("/files/{fileId}")
  public ResponseEntity<byte[]> file(@AuthenticationPrincipal Person actor, @PathVariable Long fileId) {
    FileContent f = receipts.file(actor, fileId);
    return ResponseEntity.ok()
        .contentType(MediaType.parseMediaType(f.contentType()))
        // Never kept: on a shared device the image must not stay readable after logout.
        .cacheControl(CacheControl.noStore())
        .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.inline().build().toString())
        .body(f.bytes());
  }
}
