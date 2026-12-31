package com.acme.rsvp.finance.expense;

import com.acme.rsvp.exception.NotFoundException;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Keeps receipt photos and PDFs on disk. The file type is judged from its first bytes, never its name. */
@Component
public class ReceiptFileStore {

  public static final long MAX_BYTES = 5L * 1024 * 1024;

  public record Stored(String storageKey, String contentType, long sizeBytes) {}

  private record Kind(String contentType, String extension) {}

  private final Path root;

  public ReceiptFileStore(@Value("${app.receipts.dir:./data/receipts}") String dir) {
    this.root = Path.of(dir).toAbsolutePath().normalize();
  }

  /** Checks size and real type (first bytes, not the name), writes the file, returns its key. */
  public Stored save(byte[] bytes) throws IllegalArgumentException {
    if (bytes.length > MAX_BYTES) {
      throw new IllegalArgumentException("That file is larger than 5 MB.");
    }
    Kind kind = detect(bytes);
    if (kind == null) {
      throw new IllegalArgumentException(
          "That file type is not supported. Use a photo (JPEG or PNG) or a PDF.");
    }
    LocalDate today = LocalDate.now(ZoneOffset.UTC);
    String key = "%04d/%02d/%s.%s".formatted(
        today.getYear(), today.getMonthValue(), UUID.randomUUID(), kind.extension());
    Path target = root.resolve(key);
    try {
      Files.createDirectories(target.getParent());
      Files.write(target, bytes);
    } catch (IOException e) {
      throw new UncheckedIOException("Could not store the receipt file", e);
    }
    return new Stored(key, kind.contentType(), bytes.length);
  }

  public byte[] read(String storageKey) {
    Path p = resolve(storageKey);
    if (p == null || !Files.isRegularFile(p)) {
      throw new NotFoundException("File not found");
    }
    try {
      return Files.readAllBytes(p);
    } catch (IOException e) {
      throw new UncheckedIOException("Could not read the receipt file", e);
    }
  }

  public void delete(String storageKey) {
    Path p = resolve(storageKey);
    if (p == null) return;
    try {
      Files.deleteIfExists(p);
    } catch (IOException e) {
      throw new UncheckedIOException("Could not delete the receipt file", e);
    }
  }

  /** The file's path, or null when the key points outside the receipts directory. */
  private Path resolve(String storageKey) {
    if (storageKey == null || storageKey.isBlank()) return null;
    Path p = root.resolve(storageKey).normalize();
    return p.startsWith(root) && !p.equals(root) ? p : null;
  }

  private static Kind detect(byte[] b) {
    if (b.length >= 3 && (b[0] & 0xFF) == 0xFF && (b[1] & 0xFF) == 0xD8 && (b[2] & 0xFF) == 0xFF) {
      return new Kind("image/jpeg", "jpg");
    }
    if (b.length >= 4 && (b[0] & 0xFF) == 0x89 && b[1] == 'P' && b[2] == 'N' && b[3] == 'G') {
      return new Kind("image/png", "png");
    }
    if (b.length >= 12 && b[0] == 'R' && b[1] == 'I' && b[2] == 'F' && b[3] == 'F'
        && b[8] == 'W' && b[9] == 'E' && b[10] == 'B' && b[11] == 'P') {
      return new Kind("image/webp", "webp");
    }
    if (b.length >= 4 && b[0] == '%' && b[1] == 'P' && b[2] == 'D' && b[3] == 'F') {
      return new Kind("application/pdf", "pdf");
    }
    return null;
  }
}
