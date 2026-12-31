/******************************************************************************
 * Copyright (c) 2026 Contributors to the Eclipse Foundation
 *
 * See the NOTICE file(s) distributed with this work for additional
 * information regarding copyright ownership.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0.
 *
 * SPDX-License-Identifier: EPL-2.0
 *****************************************************************************/
package org.eclipse.openvsx.scanning;

import java.io.ByteArrayOutputStream;
import java.io.FileOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.stream.IntStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.apache.commons.compress.archivers.zip.ExtraFieldUtils;
import org.apache.commons.compress.archivers.zip.UnicodeCommentExtraField;
import org.apache.commons.compress.archivers.zip.Zip64Mode;
import org.apache.commons.compress.archivers.zip.ZipArchiveEntry;
import org.apache.commons.compress.archivers.zip.ZipArchiveOutputStream;
import org.apache.commons.compress.archivers.zip.ZipExtraField;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import org.eclipse.openvsx.entities.ExtensionScan;
import org.eclipse.openvsx.entities.UserData;
import org.eclipse.openvsx.util.TempFile;

import static org.junit.jupiter.api.Assertions.*;

class MaliciousZipCheckServiceTest {

    @TempDir
    Path tempDir;

    private MaliciousZipCheckService service;

    @BeforeEach
    void setUp() {
        service = new MaliciousZipCheckService();
    }

    // --- Extra fields checks ---

    @Test
    void check_passesWhenNoExtraFields() throws Exception {
        TempFile extensionFile = createZipWithContent("clean.vsix", "clean.txt", "This is clean content");

        var result = service.check(createContext(extensionFile));

        assertTrue(result.passed());
        assertTrue(result.failures().isEmpty());
    }

    @Test
    void check_failsWhenExtraFieldsAreFound() throws Exception {
        TempFile extensionFile = createZipWithExtraField("extra.vsix", "extra.txt", "The content is clean");

        var result = service.check(createContext(extensionFile));

        assertFalse(result.passed());
        assertEquals(1, result.failures().size());
        assertEquals("EXTRA_FIELDS_DETECTED", result.failures().getFirst().ruleName());
        assertTrue(result.failures().getFirst().reason().contains("extension file contains zip entries"));
    }

    // --- Duplicate entries checks ---

    @Test
    void check_passesForCleanZip() throws Exception {
        TempFile extensionFile = createZipWithEntries(
                "clean-entries.vsix",
                "extension/package.json",
                "extension/README.md");

        var result = service.check(createContext(extensionFile));

        assertTrue(result.passed());
        assertTrue(result.failures().isEmpty());
    }

    @Test
    void check_failsWhenEntriesCollideAfterBackslashNormalization() throws Exception {
        TempFile extensionFile = createZipWithEntries(
                "duplicate-backslash.vsix",
                "extension/package.json",
                "extension\\package.json");

        var result = service.check(createContext(extensionFile));

        assertFalse(result.passed());
        assertEquals(1, result.failures().size());
        assertEquals("DUPLICATE_NORMALIZED_ENTRIES", result.failures().getFirst().ruleName());
        assertTrue(result.failures().getFirst().reason().contains("duplicate zip entries"));
    }

    @Test
    void check_failsWhenEntriesCollideAfterDoubleBackslashNormalization() throws Exception {
        TempFile extensionFile = createZipWithEntries(
                "duplicate-backslash.vsix",
                "extension/package.json",
                "extension\\\\package.json");

        var result = service.check(createContext(extensionFile));

        assertFalse(result.passed());
        assertEquals(1, result.failures().size());
        assertEquals("DUPLICATE_NORMALIZED_ENTRIES", result.failures().getFirst().ruleName());
        assertTrue(result.failures().getFirst().reason().contains("duplicate zip entries"));
    }

    @Test
    void check_failsWhenEntriesCollideAfterDotSegmentNormalization() throws Exception {
        TempFile extensionFile = createZipWithEntries(
                "dot-segment.vsix",
                "extension/package.json",
                "extension/./package.json");

        var result = service.check(createContext(extensionFile));

        assertFalse(result.passed());
        assertEquals(1, result.failures().size());
        assertEquals("DUPLICATE_NORMALIZED_ENTRIES", result.failures().getFirst().ruleName());
    }

    @Test
    void check_failsWhenEntriesCollideAfterDotDotSegmentNormalization() throws Exception {
        TempFile extensionFile = createZipWithEntries(
                "dotdot-segment.vsix",
                "extension/package.json",
                "extension/sub/../package.json");

        var result = service.check(createContext(extensionFile));

        assertFalse(result.passed());
        assertEquals(2, result.failures().size());
        assertEquals("DUPLICATE_NORMALIZED_ENTRIES", result.failures().getFirst().ruleName());
        assertEquals("UNSAFE_PATH_DETECTED", result.failures().getLast().ruleName());
    }

    @Test
    void check_failsWhenEntriesCollideAfterDotDotSegmentNormalizationMultipleSlashes() throws Exception {
        TempFile extensionFile = createZipWithEntries(
                "dotdot-segment.vsix",
                "extension\\/package.json",
                "extension/package.json");

        var result = service.check(createContext(extensionFile));

        assertFalse(result.passed());
        assertEquals(1, result.failures().size());
        assertEquals("DUPLICATE_NORMALIZED_ENTRIES", result.failures().getFirst().ruleName());
    }

    @Test
    void check_failsWhenEntriesCollideAfterDotDotSegmentNormalizationMultipleSlashes2() throws Exception {
        TempFile extensionFile = createZipWithEntries(
                "dotdot-segment.vsix",
                "extension/\\package.json",
                "extension/package.json");

        var result = service.check(createContext(extensionFile));

        assertFalse(result.passed());
        assertEquals(1, result.failures().size());
        assertEquals("DUPLICATE_NORMALIZED_ENTRIES", result.failures().getFirst().ruleName());
    }

    // The separators have to be unified before the dot segments are resolved: yauzl does both.
    @ParameterizedTest
    @ValueSource(
        strings = {
            "extension\\.\\package.json",
            "extension/.\\package.json",
            "extension/Package.json",
            "Extension/package.json",
            "extension/package.j\u017Fon",
            "extension/package.json.",
            "extension/package.json ",
            "extension/. /package.json"
        }
    )
    void check_failsWhenEntriesExtractToTheSameFile(String duplicate) throws Exception {
        TempFile extensionFile = createZipWithEntries("same-file.vsix", "extension/package.json", duplicate);

        var result = service.check(createContext(extensionFile));

        assertEquals(1, result.failures().size());
        assertEquals("DUPLICATE_NORMALIZED_ENTRIES", result.failures().getFirst().ruleName());
    }

    @ParameterizedTest
    @CsvSource(
        {
            "extension.vsixmanifest,extension/.vsixmanifest",
            "extension/.vsixmanifest,extension.vsixmanifest",
            "extension.vsixmanifest,extension\\.VsixManifest"
        }
    )
    void check_failsWhenAnEntryExtractsToTheManifest(String first, String second) throws Exception {
        TempFile extensionFile = createZipWithEntries("manifest.vsix", first, second);

        var result = service.check(createContext(extensionFile));

        assertEquals(1, result.failures().size());
        assertEquals("DUPLICATE_NORMALIZED_ENTRIES", result.failures().getFirst().ruleName());
    }

    @ParameterizedTest
    @CsvSource(
        {
            "caf\u00E9,cafe\u0301",
            "stra\u00DFe,stra\u1E9Ee",
            "\u0390,\u03AA\u0301",
            "\u1FB7,\u0391\u0342\u0345"
        }
    )
    void check_failsWhenEntriesDifferInUnicodeCaseOrForm(String first, String second) throws Exception {
        TempFile extensionFile = createZipWithEntries(
                "unicode.vsix",
                "extension/" + first + ".js",
                "extension/" + second + ".js");

        var result = service.check(createContext(extensionFile));

        assertEquals(1, result.failures().size());
        assertEquals("DUPLICATE_NORMALIZED_ENTRIES", result.failures().getFirst().ruleName());
    }

    // yauzl decodes a name without the UTF-8 flag as CP437: these become caf\u251C\u2310.js and \u263A.js.
    @ParameterizedTest
    @ValueSource(strings = { "extension/caf\u00E9.js", "extension/\u0001.js" })
    void check_failsWhenANameNeedsTheMissingUtf8Flag(String name) throws Exception {
        assertEquals(
                "AMBIGUOUS_CENTRAL_DIRECTORY",
                service.check(createContext(createZipWithUtf8Flag(false, name))).failures().getFirst().ruleName());
        assertTrue(service.check(createContext(createZipWithUtf8Flag(true, name))).passed());
    }

    @Test
    void check_passesForAsciiNamesWithoutTheUtf8Flag() throws Exception {
        var extensionFile = createZipWithUtf8Flag(false, "extension/package.json", "extension/a b~{}.js");

        assertTrue(service.check(createContext(extensionFile)).passed());
    }

    // --- Unsafe paths checks ---

    @ParameterizedTest
    @ValueSource(
        strings = {
            "extensionpackage.json",
            "extension.js",
            "extension/package.json::$DATA",
            "extension/PACKAG~1.JSO",
            "extension/DIST~1/main.js",
            "extension\\..\\..\\pwned.txt"
        }
    )
    void check_failsWhenEditorsWouldRedirectTheEntry(String name) throws Exception {
        TempFile extensionFile = createZipWithEntries("redirected.vsix", "extension/package.json", name);

        var result = service.check(createContext(extensionFile));

        assertEquals(1, result.failures().size());
        assertEquals("UNSAFE_PATH_DETECTED", result.failures().getFirst().ruleName());
    }

    // 16,000 marks of each kind take quadratic time to normalize when they are in the wrong order.
    @ParameterizedTest
    @CsvSource({ ".,.", "\u0315,\u0300" })
    void check_refusesOverlongNamesQuickly(String first, String second) throws Exception {
        var longName = first.repeat(16_000) + second.repeat(16_000);
        var names = IntStream.range(0, 50).mapToObj(i -> longName + i).toArray(String[]::new);
        TempFile extensionFile = createZipWithEntries("long.vsix", names);

        var result = assertTimeout(Duration.ofSeconds(5), () -> service.check(createContext(extensionFile)));

        assertEquals("UNSAFE_PATH_DETECTED", result.failures().getFirst().ruleName());
    }

    @Test
    void check_limitsTheLengthOfAPathSegment() throws Exception {
        var segment = "a".repeat(255);
        var longest = createZipWithEntries("longest.vsix", "extension/" + segment + "/" + segment);
        var tooLong = createZipWithEntries("too-long.vsix", "extension\\" + segment + "a\\b.js");

        assertTrue(service.check(createContext(longest)).passed());
        assertEquals("UNSAFE_PATH_DETECTED", service.check(createContext(tooLong)).failures().getFirst().ruleName());
    }

    @Test
    void check_passesForUsualPackageLayout() throws Exception {
        TempFile extensionFile = createZipWithEntries(
                "layout.vsix",
                "extension.vsixmanifest",
                "[Content_Types].xml",
                "extension/",
                "extension/package.json",
                "extension/dist/package.json",
                "extension/.vscodeignore",
                "extension/lib~1.2.3/main.js",
                "extension/extension.js");

        assertTrue(service.check(createContext(extensionFile)).passed());
    }

    @Test
    void check_failsWhenAbsolutePathIsFound() throws Exception {
        TempFile extensionFile = createZipWithEntries("extra.vsix", "/etc/passwd");

        var result = service.check(createContext(extensionFile));

        assertFalse(result.passed());
        assertEquals(1, result.failures().size());
        assertEquals("UNSAFE_PATH_DETECTED", result.failures().getFirst().ruleName());
        assertTrue(
                result.failures().getFirst().reason()
                        .contains("extension file contains zip entries with a suspicious path"));
    }

    @Test
    void check_failsWhenPathTraversalIsFound() throws Exception {
        TempFile extensionFile = createZipWithEntries("extra.vsix", "abc/../../test.txt");

        var result = service.check(createContext(extensionFile));

        assertFalse(result.passed());
        assertEquals(1, result.failures().size());
        assertEquals("UNSAFE_PATH_DETECTED", result.failures().getFirst().ruleName());
        assertTrue(
                result.failures().getFirst().reason()
                        .contains("extension file contains zip entries with a suspicious path"));
    }

    // --- Central directory checks ---

    @Test
    void check_failsWhenBytesArePrepended() throws Exception {
        var zip = zipBytes("extension/package.json");
        var prepended = new byte[zip.length + 16];
        System.arraycopy(zip, 0, prepended, 16, zip.length);
        Path zipPath = tempDir.resolve("prepended.vsix");
        Files.write(zipPath, prepended);

        var result = service.check(createContext(new TempFile(zipPath)));

        assertFalse(result.passed());
        assertEquals(1, result.failures().size());
        assertEquals("AMBIGUOUS_CENTRAL_DIRECTORY", result.failures().getFirst().ruleName());
    }

    @Test
    void check_passesForZipWithArchiveComment() throws Exception {
        Path zipPath = tempDir.resolve("archive-comment.vsix");
        try (ZipOutputStream zos = new ZipOutputStream(new FileOutputStream(zipPath.toFile()))) {
            zos.setComment("built by a packaging tool");
            zos.putNextEntry(new ZipEntry("extension/package.json"));
            zos.closeEntry();
        }

        assertTrue(service.check(createContext(new TempFile(zipPath))).passed());
    }

    // Editors refuse such an archive too; searching on for another end record would diverge from them.
    @Test
    void check_failsWhenArchiveCommentContainsEndRecordSignature() throws Exception {
        Path zipPath = tempDir.resolve("archive-comment-signature.vsix");
        try (ZipOutputStream zos = new ZipOutputStream(new FileOutputStream(zipPath.toFile()))) {
            zos.setComment("PK\u0005\u0006" + "x".repeat(32));
            zos.putNextEntry(new ZipEntry("extension/package.json"));
            zos.closeEntry();
        }

        var result = service.check(createContext(new TempFile(zipPath)));

        assertFalse(result.passed());
        assertEquals("AMBIGUOUS_CENTRAL_DIRECTORY", result.failures().getFirst().ruleName());
    }

    @Test
    void check_failsWhenEntryCountIsTooLow() throws Exception {
        var zip = zipBytes("extension/package.json", "extension/extra.txt");
        eocd(zip).putShort(8, (short) 1).putShort(10, (short) 1);
        Path zipPath = tempDir.resolve("count.vsix");
        Files.write(zipPath, zip);

        var result = service.check(createContext(new TempFile(zipPath)));

        assertFalse(result.passed());
        assertEquals(1, result.failures().size());
        assertEquals("AMBIGUOUS_CENTRAL_DIRECTORY", result.failures().getFirst().ruleName());
    }

    @Test
    void checkCentralDirectory_passesForPlainZip() throws Exception {
        assertTrue(MaliciousZipCheckService.checkCentralDirectory(write(zipBytes("a.txt", "b.txt")), 2).passed());
    }

    @Test
    void checkCentralDirectory_passesForConsistentZip64Record() throws Exception {
        var zip = zipBytes("a.txt", "b.txt");
        var eocd = eocd(zip);
        var withZip64 = insertZip64Record(zip, eocd.getShort(10), eocd.getInt(12), eocd.getInt(16));

        assertTrue(MaliciousZipCheckService.checkCentralDirectory(write(withZip64), 2).passed());
    }

    @Test
    void checkCentralDirectory_acceptsZip64OverflowMarkers() throws Exception {
        Path zipPath = tempDir.resolve("zip64.vsix");
        try (var zos = new ZipArchiveOutputStream(zipPath.toFile())) {
            zos.setUseZip64(Zip64Mode.Always);
            zos.putArchiveEntry(new ZipArchiveEntry("a.txt"));
            zos.write("a".getBytes(StandardCharsets.UTF_8));
            zos.closeArchiveEntry();
        }

        assertTrue(MaliciousZipCheckService.checkCentralDirectory(zipPath, 1).passed());
    }

    @Test
    void checkCentralDirectory_failsWhenZip64RecordDisagrees() throws Exception {
        var zip = zipBytes("a.txt", "b.txt");
        var eocd = eocd(zip);
        var firstRecordLength = 46 + "a.txt".length();
        var withZip64 = insertZip64Record(
                zip,
                1,
                eocd.getInt(12) - firstRecordLength,
                eocd.getInt(16) + firstRecordLength);

        var result = MaliciousZipCheckService.checkCentralDirectory(write(withZip64), 2);

        assertFalse(result.passed());
        assertEquals("AMBIGUOUS_CENTRAL_DIRECTORY", result.failures().getFirst().ruleName());
    }

    @Test
    void checkCentralDirectory_failsWhenBytesFollowEndRecord() throws Exception {
        var zip = zipBytes("a.txt");
        var trailing = new byte[zip.length + 8];
        System.arraycopy(zip, 0, trailing, 0, zip.length);

        assertFalse(MaliciousZipCheckService.checkCentralDirectory(write(trailing), 1).passed());
    }

    // --- Helper methods ---

    private byte[] zipBytes(String... entryNames) throws Exception {
        var out = new ByteArrayOutputStream();
        try (ZipOutputStream zos = new ZipOutputStream(out)) {
            for (var name : entryNames) {
                zos.putNextEntry(new ZipEntry(name));
                zos.write(name.getBytes(StandardCharsets.UTF_8));
                zos.closeEntry();
            }
        }
        return out.toByteArray();
    }

    private static ByteBuffer eocd(byte[] zip) {
        return ByteBuffer.wrap(zip, zip.length - 22, 22).slice().order(ByteOrder.LITTLE_ENDIAN);
    }

    // Inserts a ZIP64 end record and locator before the end record of a zip without archive comment.
    private static byte[] insertZip64Record(byte[] zip, long entries, long cdSize, long cdOffset) {
        var eocdPos = zip.length - 22;
        var out = ByteBuffer.allocate(zip.length + 56 + 20).order(ByteOrder.LITTLE_ENDIAN);
        out.put(zip, 0, eocdPos);
        out.putInt(0x06064b50).putLong(44).putShort((short) 45).putShort((short) 45).putInt(0).putInt(0)
                .putLong(entries).putLong(entries).putLong(cdSize).putLong(cdOffset);
        out.putInt(0x07064b50).putInt(0).putLong(eocdPos).putInt(1);
        out.put(zip, eocdPos, 22);
        return out.array();
    }

    private Path write(byte[] zip) throws Exception {
        return Files.write(Files.createTempFile(tempDir, "zip", ".vsix"), zip);
    }

    private TempFile createZipWithContent(String zipFileName, String entryName, String content) throws Exception {
        Path zipPath = tempDir.resolve(zipFileName);
        try (ZipOutputStream zos = new ZipOutputStream(new FileOutputStream(zipPath.toFile()))) {
            zos.putNextEntry(new ZipEntry(entryName));
            zos.write(content.getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
        }
        return new TempFile(zipPath);
    }

    private TempFile createZipWithExtraField(String zipFileName, String entryName, String content) throws Exception {
        Path zipPath = tempDir.resolve(zipFileName);
        try (ZipOutputStream zos = new ZipOutputStream(new FileOutputStream(zipPath.toFile()))) {
            ZipEntry entry = new ZipEntry(entryName);
            var field = new UnicodeCommentExtraField("sample data", "sample data".getBytes());
            var data = ExtraFieldUtils.mergeLocalFileDataData(new ZipExtraField[] { field });
            entry.setExtra(data);
            zos.putNextEntry(entry);
            zos.write(content.getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
        }
        return new TempFile(zipPath);
    }

    private TempFile createZipWithEntries(String zipFileName, String... entryNames) throws Exception {
        Path zipPath = tempDir.resolve(zipFileName);
        try (ZipOutputStream zos = new ZipOutputStream(new FileOutputStream(zipPath.toFile()))) {
            for (var name : entryNames) {
                zos.putNextEntry(new ZipEntry(name));
                zos.write(new byte[0]);
                zos.closeEntry();
            }
        }
        return new TempFile(zipPath);
    }

    private TempFile createZipWithUtf8Flag(boolean flag, String... names) throws Exception {
        var path = tempDir.resolve("flag-" + flag + ".vsix");
        try (var zip = new ZipArchiveOutputStream(path.toFile())) {
            zip.setEncoding("UTF-8");
            zip.setUseLanguageEncodingFlag(flag);
            for (var name : names) {
                zip.putArchiveEntry(new ZipArchiveEntry(name));
                zip.closeArchiveEntry();
            }
        }
        return new TempFile(path);
    }

    private PublishCheck.Context createContext(TempFile extensionFile) {
        ExtensionScan scan = new ExtensionScan();
        scan.setNamespaceName("test-namespace");
        scan.setExtensionName("test-extension");
        scan.setExtensionVersion("1.0.0");

        UserData user = new UserData();
        user.setLoginName("testuser");

        return new PublishCheck.Context(scan, extensionFile, user);
    }
}
