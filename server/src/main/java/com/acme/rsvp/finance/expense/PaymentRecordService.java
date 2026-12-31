package com.acme.rsvp.finance.expense;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.text.NumberFormat;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

import javax.imageio.ImageIO;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.pdmodel.font.encoding.WinAnsiEncoding;
import org.apache.pdfbox.pdmodel.graphics.image.JPEGFactory;
import org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.util.HtmlUtils;

import com.acme.rsvp.exception.ConflictException;
import com.acme.rsvp.exception.NotFoundException;
import com.acme.rsvp.finance.FinanceAccess;
import com.acme.rsvp.finance.FinanceAccess.Capability;
import com.acme.rsvp.finance.FinanceDepartment;
import com.acme.rsvp.finance.FinanceDepartmentRepository;
import com.acme.rsvp.finance.expense.ExpenseDtos.LineDto;
import com.acme.rsvp.finance.expense.ExpenseDtos.PayoutDto;
import com.acme.rsvp.finance.expense.ExpenseDtos.ReceiptDto;
import com.acme.rsvp.model.Person;
import com.acme.rsvp.repository.PersonRepository;
import com.acme.rsvp.service.EmailService;
import com.acme.rsvp.service.ProtectedRoleGuard;

/**
 * The record of one payment: a PDF of what was paid, to whom and for which expenses, followed by
 * the receipts' photos. Made on request from the payment's lines, so it always matches the
 * database; the same bytes are downloaded from the site and attached to the email.
 *
 * <p>A voided payment has no record: its lines no longer belong to it.
 */
@Service
@Transactional
public class PaymentRecordService {

  private static final Logger log = LoggerFactory.getLogger(PaymentRecordService.class);
  private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.US);
  /** Above this the email carries the record without the photos; mail servers refuse large messages. */
  static final int MAX_EMAILED_BYTES = 15 * 1024 * 1024;
  static final String EMAIL_OFF = "Email is switched off, so the record cannot be emailed. Download it instead.";

  public record RecordFile(String fileName, byte[] bytes) {}

  private final FinanceAccess access;
  private final ProtectedRoleGuard guard;
  private final PayoutRepository payouts;
  private final ExpenseLineRepository lines;
  private final ReceiptRepository receipts;
  private final ReceiptFileRepository files;
  private final ReceiptFileStore fileStore;
  private final ReceiptService receiptService;
  private final FinanceDepartmentRepository departments;
  private final PersonRepository persons;
  private final EmailService email;

  public PaymentRecordService(FinanceAccess access, ProtectedRoleGuard guard, PayoutRepository payouts,
      ExpenseLineRepository lines, ReceiptRepository receipts, ReceiptFileRepository files,
      ReceiptFileStore fileStore, ReceiptService receiptService, FinanceDepartmentRepository departments,
      PersonRepository persons, EmailService email) {
    this.access = access;
    this.guard = guard;
    this.payouts = payouts;
    this.lines = lines;
    this.receipts = receipts;
    this.files = files;
    this.fileStore = fileStore;
    this.receiptService = receiptService;
    this.departments = departments;
    this.persons = persons;
    this.email = email;
  }

  /* ---------------------------------------------------------------- downloading */

  /** The record, for someone who may read the fund's expenses. */
  @Transactional(readOnly = true)
  public RecordFile forFund(Person actor, String dept, Long payoutId) {
    FinanceDepartment d = access.require(actor, dept, Capability.EXPENSE_READ);
    Payout p = payouts.findById(payoutId)
        .filter(x -> Objects.equals(x.getDepartmentId(), d.getId()))
        .orElseThrow(PaymentRecordService::notFound);
    return new RecordFile(fileName(d, p), build(d, p, true));
  }

  /** The record, for the person who was paid. Anyone else's payment is "not found". */
  @Transactional(readOnly = true)
  public RecordFile forPayee(Person actor, Long payoutId) {
    Payout p = payouts.findById(payoutId).orElseThrow(PaymentRecordService::notFound);
    boolean mine = actor != null && (guard.isSuperAdmin(actor) || Objects.equals(p.getPayeePersonId(), actor.getId()));
    if (!mine) throw notFound();
    FinanceDepartment d = departments.findById(p.getDepartmentId()).orElseThrow(PaymentRecordService::notFound);
    return new RecordFile(fileName(d, p), build(d, p, true));
  }

  /* ---------------------------------------------------------------- emailing */

  /** The treasurer sends the record by hand, for the first time or again. */
  public PayoutDto send(Person actor, String dept, Long payoutId) {
    FinanceDepartment d = access.require(actor, dept, Capability.EXPENSE_REVIEW);
    Payout p = payouts.findById(payoutId)
        .filter(x -> Objects.equals(x.getDepartmentId(), d.getId()))
        .orElseThrow(PaymentRecordService::notFound);
    if (p.isVoided()) throw new ConflictException("This payment was voided, so it has no record.");
    if (!email.isEnabled()) throw new ConflictException(EMAIL_OFF);
    if (!emailRecord(p.getId())) {
      throw new ConflictException("The email could not be sent. Try again, or download the record.");
    }
    return PayoutService.toDto(p, persons.findById(p.getPayeePersonId()).orElse(null));
  }

  /**
   * Emails the record to the person paid, with a copy to the fund's records mailbox. Called after
   * the payment is saved; it never throws, so a failed email never undoes a payment. Returns
   * whether it was sent.
   */
  public boolean emailRecord(Long payoutId) {
    try {
      if (!email.isEnabled()) return false;
      Payout p = payouts.findById(payoutId).orElse(null);
      if (p == null || p.isVoided()) return false;
      FinanceDepartment d = departments.findById(p.getDepartmentId()).orElseThrow();
      Person payee = persons.findById(p.getPayeePersonId()).orElse(null);
      String to = payee == null ? null : blankToNull(payee.getEmail());
      String copy = blankToNull(d.getRecordsEmail());
      if (to == null) { to = copy; copy = null; }
      if (to == null) return false;

      byte[] pdf = build(d, p, true);
      boolean full = pdf.length <= MAX_EMAILED_BYTES;
      if (!full) pdf = build(d, p, false);

      String fund = shortName(d);
      String name = payee == null ? "there" : payee.getFirstName();
      String what = money(p.getAmount()) + " by " + methodText(p) + " on " + DAY.format(p.getPaidOn());
      String more = full
          ? "The payment record is attached: what was paid, and the receipts."
          : "The payment record is attached without the receipt photos, which are too large to email. "
              + "The full record can be downloaded from the site.";
      String text = "Salaam " + name + ",\n\n" + fund + " has paid you " + what + ".\n\n" + more + "\n\n"
          + "Payment No. " + p.getId() + (p.getReference() == null ? "" : "\nReference: " + p.getReference())
          + "\n\nAnjuman-e-Ezzi, Washington DC";
      String html = "<p>Salaam " + HtmlUtils.htmlEscape(name) + ",</p><p>" + HtmlUtils.htmlEscape(fund)
          + " has paid you <strong>" + HtmlUtils.htmlEscape(what) + "</strong>.</p><p>" + HtmlUtils.htmlEscape(more)
          + "</p><p>Payment No. " + p.getId()
          + (p.getReference() == null ? "" : "<br>Reference: " + HtmlUtils.htmlEscape(p.getReference()))
          + "</p><p>Anjuman-e-Ezzi, Washington DC</p>";
      // No amount in the subject: subjects show in notifications and mail logs.
      boolean sent = email.sendPrivateWithAttachment(to, copy, fund + " payment record No. " + p.getId(), html, text,
          fileName(d, p), "application/pdf", pdf);
      if (sent) {
        p.setRecordEmailedAt(OffsetDateTime.now());
        payouts.save(p);
      }
      return sent;
    } catch (RuntimeException e) {
      log.warn("Could not email the record of payment {}: {}", payoutId, e.getClass().getSimpleName());
      return false;
    }
  }

  /**
   * Tells the person paid and the records mailbox that a payment whose record they were emailed
   * no longer stands. Nothing is sent for a payment whose record never went out.
   */
  public boolean emailVoided(Long payoutId) {
    try {
      if (!email.isEnabled()) return false;
      Payout p = payouts.findById(payoutId).orElse(null);
      if (p == null || !p.isVoided() || p.getRecordEmailedAt() == null) return false;
      FinanceDepartment d = departments.findById(p.getDepartmentId()).orElseThrow();
      Person payee = persons.findById(p.getPayeePersonId()).orElse(null);
      String to = payee == null ? null : blankToNull(payee.getEmail());
      String copy = blankToNull(d.getRecordsEmail());
      if (to == null) { to = copy; copy = null; }
      if (to == null) return false;

      String fund = shortName(d);
      String name = payee == null ? "there" : payee.getFirstName();
      String line = fund + " payment No. " + p.getId() + " of " + DAY.format(p.getPaidOn())
          + " was recorded by mistake and has been voided. Please disregard its payment record.";
      String reason = "Reason: " + p.getVoidReason();
      String after = "The expenses it covered are owed again and will be paid with a new payment.";
      String text = "Salaam " + name + ",\n\n" + line + "\n" + reason + "\n\n" + after
          + "\n\nAnjuman-e-Ezzi, Washington DC";
      String html = "<p>Salaam " + HtmlUtils.htmlEscape(name) + ",</p><p>" + HtmlUtils.htmlEscape(line) + "<br>"
          + HtmlUtils.htmlEscape(reason) + "</p><p>" + HtmlUtils.htmlEscape(after)
          + "</p><p>Anjuman-e-Ezzi, Washington DC</p>";
      return email.sendPrivateWithAttachment(to, copy, fund + " payment No. " + p.getId() + " was voided", html, text,
          null, null, null);
    } catch (RuntimeException e) {
      log.warn("Could not email the voiding of payment {}: {}", payoutId, e.getClass().getSimpleName());
      return false;
    }
  }

  /* ---------------------------------------------------------------- the document */

  /** One line of the record's table. */
  private record Row(LocalDate date, String store, String what, String category, BigDecimal amount) {}

  private byte[] build(FinanceDepartment d, Payout p, boolean withFiles) {
    if (p.isVoided()) throw new ConflictException("This payment was voided, so it has no record.");
    List<ExpenseLine> paid = lines.findByPayoutIdOrderByIdAsc(p.getId());
    List<Long> receiptIds = paid.stream().map(ExpenseLine::getReceiptId).filter(Objects::nonNull).distinct().toList();
    List<ReceiptDto> dtos = receiptService.toDtos(receipts.findAllById(receiptIds)).stream()
        .sorted((a, b) -> a.purchasedOn().compareTo(b.purchasedOn())).toList();

    List<Row> rows = new ArrayList<>();
    List<Row> declined = new ArrayList<>();
    for (ReceiptDto r : dtos) {
      for (LineDto l : r.lines()) {
        String what = l.eventLabel() != null ? l.eventLabel() : shortName(d) + ", general";
        String category = (l.categoryName() == null ? "" : l.categoryName())
            + (l.description() == null ? "" : " (" + l.description() + ")");
        if (Objects.equals(l.payoutId(), p.getId())) {
          rows.add(new Row(r.purchasedOn(), r.storeName(), what, category, l.amount()));
        } else if ("DECLINED".equals(l.status()) && d.getCode().equals(l.fundCode())) {
          declined.add(new Row(r.purchasedOn(), r.storeName(), l.declinedReason(), category, l.amount()));
        }
      }
    }
    Person payee = persons.findById(p.getPayeePersonId()).orElse(null);
    Person recorder = p.getRecordedBy() == null ? null : persons.findById(p.getRecordedBy()).orElse(null);
    Map<Long, List<ReceiptFile>> filesBy = files.findByReceiptIdInOrderByIdAsc(receiptIds).stream()
        .collect(Collectors.groupingBy(ReceiptFile::getReceiptId));

    List<PDDocument> opened = new ArrayList<>();
    try (PDDocument doc = new PDDocument()) {
      Sheet s = new Sheet(doc);
      s.title(d.getName(), "Payment record No. " + p.getId());
      s.fact("Paid to", payee == null ? "Unknown person" : payee.getFirstName() + " " + payee.getLastName());
      s.fact("Paid on", DAY.format(p.getPaidOn()) + " by " + methodText(p)
          + (p.getReference() == null ? "" : "  ·  " + p.getReference()));
      s.fact("Amount", money(p.getAmount()));
      s.fact("Recorded by", recorder == null ? "Unknown person" : recorder.getFirstName() + " " + recorder.getLastName());
      s.gap(14);

      s.tableHead();
      for (Row r : rows) s.tableRow(DAY.format(r.date()), r.store(), r.what(), r.category(), money(r.amount()));
      s.total(money(p.getAmount()));

      if (!declined.isEmpty()) {
        s.gap(12);
        s.heading("Not approved, so not paid");
        for (Row r : declined) {
          s.line(r.store() + ", " + DAY.format(r.date()) + ": " + money(r.amount()) + " of " + r.category()
              + ". Reason: " + (r.what() == null ? "none given" : r.what()));
        }
      }
      s.gap(12);
      List<ReceiptDto> without = dtos.stream().filter(r -> r.files().isEmpty()).toList();
      for (ReceiptDto r : without) {
        s.line("No receipt was attached for " + r.storeName() + ", " + DAY.format(r.purchasedOn()) + ". Reason given: "
            + (r.noFileReason() == null ? "none" : r.noFileReason()));
      }
      if (!without.isEmpty()) s.gap(8);
      s.note(withFiles
          ? "The receipts follow, one file to a page."
          : "The receipt photos are left out of this copy because of its size. The full record is on the site.");
      s.close();

      if (withFiles) {
        for (ReceiptDto r : dtos) {
          List<ReceiptFile> fs = filesBy.getOrDefault(r.id(), List.of());
          for (int i = 0; i < fs.size(); i++) {
            String caption = r.storeName() + ", " + DAY.format(r.purchasedOn()) + ", " + money(r.total())
                + (fs.size() > 1 ? " (file " + (i + 1) + " of " + fs.size() + ")" : "");
            addFile(doc, opened, fs.get(i), caption);
          }
        }
      }
      ByteArrayOutputStream out = new ByteArrayOutputStream();
      doc.save(out);
      return out.toByteArray();
    } catch (IOException e) {
      throw new IllegalStateException("Could not make the payment record", e);
    } finally {
      for (PDDocument o : opened) {
        try { o.close(); } catch (IOException ignored) { /* nothing more to do with it */ }
      }
    }
  }

  /** A photo on its own page under its caption; a PDF's own pages after a caption page line. */
  private void addFile(PDDocument doc, List<PDDocument> opened, ReceiptFile f, String caption) throws IOException {
    try {
      byte[] bytes = fileStore.read(f.getStorageKey());
      if ("application/pdf".equals(f.getContentType())) {
        PDDocument src = Loader.loadPDF(bytes);
        opened.add(src);
        Sheet s = new Sheet(doc);
        s.heading("Receipt: " + caption);
        s.note("This receipt is a PDF of " + src.getNumberOfPages() + (src.getNumberOfPages() == 1 ? " page" : " pages")
            + ", which " + (src.getNumberOfPages() == 1 ? "follows." : "follow."));
        s.close();
        for (PDPage page : src.getPages()) doc.importPage(page);
        return;
      }
      PDImageXObject image;
      if ("image/jpeg".equals(f.getContentType())) {
        image = JPEGFactory.createFromByteArray(doc, bytes);
      } else {
        BufferedImage read = ImageIO.read(new ByteArrayInputStream(bytes));
        if (read == null) throw new IOException("unreadable image");
        image = LosslessFactory.createFromImage(doc, read);
      }
      Sheet s = new Sheet(doc);
      s.heading("Receipt: " + caption);
      s.image(image);
      s.close();
    } catch (IOException | RuntimeException e) {
      // One unreadable file must not cost the whole record.
      Sheet s = new Sheet(doc);
      s.heading("Receipt: " + caption);
      s.note("This file could not be shown here. It can be opened on the site.");
      s.close();
    }
  }

  /** Lays text down a US Letter page from the top, starting a new page when it runs out of room. */
  private static final class Sheet {
    private static final float MARGIN = 54;
    private static final float[] COL = { 54, 124, 244, 384 };   // date, store, for, category; amount is right-aligned
    private final PDDocument doc;
    private final PDFont regular = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
    private final PDFont bold = new PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD);
    private PDPage page;
    private PDPageContentStream cs;
    private float y;

    Sheet(PDDocument doc) throws IOException {
      this.doc = doc;
      newPage();
    }

    private void newPage() throws IOException {
      if (cs != null) cs.close();
      page = new PDPage(PDRectangle.LETTER);
      doc.addPage(page);
      cs = new PDPageContentStream(doc, page);
      y = page.getMediaBox().getHeight() - MARGIN;
    }

    private float right() { return page.getMediaBox().getWidth() - MARGIN; }

    private void room(float needed) throws IOException {
      if (y - needed < MARGIN) newPage();
    }

    private void text(PDFont font, float size, float x, String value) throws IOException {
      cs.beginText();
      cs.setFont(font, size);
      cs.newLineAtOffset(x, y);
      cs.showText(clean(value));
      cs.endText();
    }

    private void textRight(PDFont font, float size, String value) throws IOException {
      String v = clean(value);
      float w = font.getStringWidth(v) / 1000 * size;
      text(font, size, right() - w, v);
    }

    /** The text shortened, with "...", until it fits the width. */
    private String fit(PDFont font, float size, String value, float width) throws IOException {
      String v = clean(value);
      if (font.getStringWidth(v) / 1000 * size <= width) return v;
      while (v.length() > 1 && font.getStringWidth(v + "...") / 1000 * size > width) v = v.substring(0, v.length() - 1);
      return v + "...";
    }

    private void rule() throws IOException {
      cs.setLineWidth(0.5f);
      cs.moveTo(MARGIN, y);
      cs.lineTo(right(), y);
      cs.stroke();
    }

    void title(String fund, String title) throws IOException {
      text(regular, 10, MARGIN, fund);
      y -= 24;
      text(bold, 18, MARGIN, title);
      y -= 14;
      rule();
      y -= 22;
    }

    void fact(String label, String value) throws IOException {
      room(16);
      text(regular, 10, MARGIN, label);
      text(bold, 10, MARGIN + 80, fit(bold, 10, value, right() - MARGIN - 80));
      y -= 16;
    }

    void heading(String value) throws IOException {
      room(20);
      text(bold, 11, MARGIN, fit(bold, 11, value, right() - MARGIN));
      y -= 16;
    }

    /** A sentence, wrapped at word breaks to the page width. */
    void line(String value) throws IOException {
      float width = right() - MARGIN;
      StringBuilder row = new StringBuilder();
      for (String word : clean(value).split(" ")) {
        String next = row.length() == 0 ? word : row + " " + word;
        if (regular.getStringWidth(next) / 1000 * 10 > width && row.length() > 0) {
          room(14);
          text(regular, 10, MARGIN, row.toString());
          y -= 14;
          row = new StringBuilder(word);
        } else {
          row = new StringBuilder(next);
        }
      }
      room(14);
      text(regular, 10, MARGIN, fit(regular, 10, row.toString(), width));
      y -= 14;
    }

    void note(String value) throws IOException {
      line(value);
    }

    void gap(float h) { y -= h; }

    void tableHead() throws IOException {
      room(40);
      text(bold, 9, COL[0], "Date");
      text(bold, 9, COL[1], "Store");
      text(bold, 9, COL[2], "For");
      text(bold, 9, COL[3], "Category");
      textRight(bold, 9, "Amount");
      y -= 6;
      rule();
      y -= 14;
    }

    void tableRow(String date, String store, String what, String category, String amount) throws IOException {
      if (y - 16 < MARGIN) { newPage(); tableHead(); }
      text(regular, 9, COL[0], date);
      text(regular, 9, COL[1], fit(regular, 9, store, COL[2] - COL[1] - 8));
      text(regular, 9, COL[2], fit(regular, 9, what, COL[3] - COL[2] - 8));
      text(regular, 9, COL[3], fit(regular, 9, category, right() - COL[3] - 70));
      textRight(regular, 9, amount);
      y -= 15;
    }

    void total(String amount) throws IOException {
      room(24);
      y += 6;
      rule();
      y -= 14;
      text(bold, 10, COL[3], "Total paid");
      textRight(bold, 10, amount);
      y -= 16;
    }

    /** The image as large as fits below where the text has reached, never enlarged. */
    void image(PDImageXObject image) throws IOException {
      float maxW = right() - MARGIN;
      float maxH = y - MARGIN;
      float scale = Math.min(1f, Math.min(maxW / image.getWidth(), maxH / image.getHeight()));
      float w = image.getWidth() * scale;
      float h = image.getHeight() * scale;
      cs.drawImage(image, MARGIN, y - h, w, h);
      y -= h;
    }

    void close() throws IOException {
      cs.close();
      cs = null;
    }

    /** Only what the built-in fonts can draw; anything else becomes "?", and line breaks become spaces. */
    private static String clean(String value) {
      if (value == null) return "";
      StringBuilder out = new StringBuilder(value.length());
      for (char c : value.toCharArray()) {
        if (c == '\n' || c == '\r' || c == '\t') out.append(' ');
        else out.append(WinAnsiEncoding.INSTANCE.contains(c) ? c : '?');
      }
      return out.toString();
    }
  }

  /* ---------------------------------------------------------------- helpers */

  private static String fileName(FinanceDepartment d, Payout p) {
    return d.getCode().toLowerCase(Locale.ROOT) + "-payment-" + p.getId() + "-" + p.getPaidOn() + ".pdf";
  }

  private static String shortName(FinanceDepartment d) {
    return "FMB".equals(d.getCode()) ? "FMB" : "NIYAZ".equals(d.getCode()) ? "Niyaz" : d.getName();
  }

  private static String methodText(Payout p) {
    return switch (p.getMethod()) {
      case CHECK -> "check";
      case ZELLE -> "Zelle";
      case CASH -> "cash";
    };
  }

  private static String money(BigDecimal v) {
    return NumberFormat.getCurrencyInstance(Locale.US).format(v);
  }

  private static String blankToNull(String s) {
    return s == null || s.isBlank() ? null : s.trim();
  }

  private static NotFoundException notFound() {
    return new NotFoundException("Payment not found");
  }
}
