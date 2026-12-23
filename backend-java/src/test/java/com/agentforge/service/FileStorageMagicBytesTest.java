package com.agentforge.service;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.agentforge.exception.BadRequestException;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class FileStorageMagicBytesTest {

    @Test
    void acceptsValidPdfXlsxAndXlsHeaders() {
        byte[] pdf = "%PDF-1.7\n".getBytes(StandardCharsets.US_ASCII);
        assertDoesNotThrow(() -> FileStorageService.validateMagicBytes(pdf, pdf.length, "pdf"));

        byte[] xlsx = new byte[] { 0x50, 0x4B, 0x03, 0x04, 0x14, 0x00, 0x00, 0x00 };
        assertDoesNotThrow(() -> FileStorageService.validateMagicBytes(xlsx, xlsx.length, "xlsx"));

        byte[] xls = new byte[] { (byte) 0xD0, (byte) 0xCF, 0x11, (byte) 0xE0, (byte) 0xA1, (byte) 0xB1, 0x1A, (byte) 0xE1 };
        assertDoesNotThrow(() -> FileStorageService.validateMagicBytes(xls, xls.length, "xls"));
    }

    @Test
    void rejectsInvalidPdfXlsxAndXlsHeaders() {
        byte[] plainText = "not a real binary".getBytes(StandardCharsets.UTF_8);
        assertThrows(BadRequestException.class, () -> FileStorageService.validateMagicBytes(plainText, plainText.length, "pdf"));
        assertThrows(BadRequestException.class, () -> FileStorageService.validateMagicBytes(plainText, plainText.length, "xlsx"));
        assertThrows(BadRequestException.class, () -> FileStorageService.validateMagicBytes(plainText, plainText.length, "xls"));
    }

    @Test
    void rejectsPeAndElfExecutablesDisguisedAsTextFormats() {
        byte[] pe = new byte[] { 0x4D, 0x5A, (byte) 0x90, 0x00 };
        byte[] elf = new byte[] { 0x7F, 0x45, 0x4C, 0x46, 0x02, 0x01 };

        for (String ext : new String[] { "csv", "txt", "md" }) {
            assertThrows(BadRequestException.class, () -> FileStorageService.validateMagicBytes(pe, pe.length, ext));
            assertThrows(BadRequestException.class, () -> FileStorageService.validateMagicBytes(elf, elf.length, ext));
        }
    }

    @Test
    void acceptsPlainTextForCsvTxtAndMd() {
        byte[] csv = "name,score\nalpha,98\n".getBytes(StandardCharsets.UTF_8);
        assertDoesNotThrow(() -> FileStorageService.validateMagicBytes(csv, csv.length, "csv"));

        byte[] txt = "hello world".getBytes(StandardCharsets.UTF_8);
        assertDoesNotThrow(() -> FileStorageService.validateMagicBytes(txt, txt.length, "txt"));

        byte[] md = "# Heading\n".getBytes(StandardCharsets.UTF_8);
        assertDoesNotThrow(() -> FileStorageService.validateMagicBytes(md, md.length, "md"));
    }
}
