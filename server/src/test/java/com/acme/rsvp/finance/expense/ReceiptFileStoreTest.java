package com.acme.rsvp.finance.expense;

import static org.junit.jupiter.api.Assertions.*;

import com.acme.rsvp.exception.NotFoundException;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ReceiptFileStoreTest {

  private static final String WRONG_TYPE =
      "That file type is not supported. Use a photo (JPEG or PNG) or a PDF.";

  @TempDir Path dir;
  ReceiptFileStore store;

  @BeforeEach
  void setUp() {
    store = new ReceiptFileStore(dir.toString());
  }

  private static byte[] withHeader(int size, int... head) {
    byte[] b = new byte[size];
    for (int i = 0; i < head.length; i++) b[i] = (byte) head[i];
    return b;
  }

  private static byte[] ascii(String s, int size) {
    byte[] b = new byte[size];
    byte[] a = s.getBytes(java.nio.charset.StandardCharsets.ISO_8859_1);
    System.arraycopy(a, 0, b, 0, a.length);
    return b;
  }

  private long fileCount() throws IOException {
    try (Stream<Path> s = Files.walk(dir)) {
      return s.filter(Files::isRegularFile).count();
    }
  }

  @Test
  void savesAndReadsBackAJpeg() {
    byte[] jpeg = withHeader(100, 0xFF, 0xD8, 0xFF, 0xE0);
    var stored = store.save(jpeg);
    assertTrue(stored.storageKey().matches("\\d{4}/\\d{2}/[0-9a-f-]{36}\\.jpg"), stored.storageKey());
    assertEquals("image/jpeg", stored.contentType());
    assertEquals(100, stored.sizeBytes());
    assertArrayEquals(jpeg, store.read(stored.storageKey()));
  }

  @Test
  void detectsPngWebpAndPdf() {
    var png = store.save(withHeader(20, 0x89, 0x50, 0x4E, 0x47));
    assertTrue(png.storageKey().endsWith(".png"));
    assertEquals("image/png", png.contentType());

    byte[] webp = ascii("RIFF", 20);
    System.arraycopy("WEBP".getBytes(), 0, webp, 8, 4);
    var w = store.save(webp);
    assertTrue(w.storageKey().endsWith(".webp"));
    assertEquals("image/webp", w.contentType());

    var pdf = store.save(ascii("%PDF-1.7", 30));
    assertTrue(pdf.storageKey().endsWith(".pdf"));
    assertEquals("application/pdf", pdf.contentType());
  }

  @Test
  void refusesHeicAndRenamedFiles() throws IOException {
    byte[] heic = ascii("", 30);
    System.arraycopy("ftypheic".getBytes(), 0, heic, 4, 8);
    var e1 = assertThrows(IllegalArgumentException.class, () -> store.save(heic));
    assertEquals(WRONG_TYPE, e1.getMessage());

    var e2 = assertThrows(IllegalArgumentException.class, () -> store.save(ascii("MZ", 30)));
    assertEquals(WRONG_TYPE, e2.getMessage());

    var e3 = assertThrows(IllegalArgumentException.class, () -> store.save(new byte[0]));
    assertEquals(WRONG_TYPE, e3.getMessage());
    assertEquals(0, fileCount());
  }

  @Test
  void refusesOverFiveMegabytes() throws IOException {
    byte[] big = withHeader((int) ReceiptFileStore.MAX_BYTES + 1, 0xFF, 0xD8, 0xFF);
    var e = assertThrows(IllegalArgumentException.class, () -> store.save(big));
    assertEquals("That file is larger than 5 MB.", e.getMessage());
    assertEquals(0, fileCount());
  }

  @Test
  void readRefusesKeysOutsideTheDirectory() {
    assertThrows(NotFoundException.class, () -> store.read("../../etc/passwd"));
    assertThrows(NotFoundException.class, () -> store.read("2026/12/missing.jpg"));
  }

  @Test
  void deleteIsQuietWhenMissing() {
    var stored = store.save(withHeader(10, 0xFF, 0xD8, 0xFF));
    store.delete(stored.storageKey());
    assertThrows(NotFoundException.class, () -> store.read(stored.storageKey()));
    assertDoesNotThrow(() -> store.delete(stored.storageKey()));
    assertDoesNotThrow(() -> store.delete("../../etc/passwd"));
  }
}
