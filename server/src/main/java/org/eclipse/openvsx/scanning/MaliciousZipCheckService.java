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

import java.io.EOFException;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.foreign.Arena;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.nio.file.Path;
import java.text.Normalizer;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.regex.Pattern;
import java.util.zip.ZipFile;

import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Service;

import org.eclipse.openvsx.util.ArchiveUtil;

@Service
@Order(0)
public class MaliciousZipCheckService implements PublishCheck {

    public static final String CHECK_TYPE = "MALICIOUS_ZIP_CHECK";
    private static final String EXTRA_FIELDS_RULE = "EXTRA_FIELDS_DETECTED";
    private static final String EXTRA_FIELDS_MESSAGE = "extension file contains zip entries with potentially harmful extra fields";
    private static final String DUPLICATE_ENTRIES_RULE = "DUPLICATE_NORMALIZED_ENTRIES";
    private static final String DUPLICATE_ENTRIES_MESSAGE = "extension file contains duplicate zip entries after path normalization";
    private static final String UNSAFE_PATH_RULE = "UNSAFE_PATH_DETECTED";
    private static final String UNSAFE_PATH_MESSAGE = "extension file contains zip entries with a suspicious path";
    private static final String AMBIGUOUS_DIRECTORY_RULE = "AMBIGUOUS_CENTRAL_DIRECTORY";
    private static final String AMBIGUOUS_DIRECTORY_MESSAGE = "extension file contains an ambiguous zip central directory";

    // An 8.3 alias such as PACKAG~1.JSO opens the file with the long name on Windows.
    private static final Pattern WINDOWS_SHORT_NAME = Pattern
            .compile("(?:^|/)[^/.]{1,6}~\\d{1,6}(?:\\.[^/.]{0,3})?(?:/|$)");

    private static final int MAX_SEGMENT_LEN = 255;
    private static final int CEN_LEN = 46;
    private static final int UTF8_FLAG = 0x800;
    private static final int EOCD_SIG = 0x06054b50;
    private static final int EOCD_LEN = 22;
    private static final int MAX_COMMENT_LEN = 0xFFFF;
    private static final int ZIP64_LOCATOR_SIG = 0x07064b50;
    private static final int ZIP64_LOCATOR_LEN = 20;
    private static final int ZIP64_EOCD_SIG = 0x06064b50;
    private static final int ZIP64_EOCD_LEN = 56;

    @Override
    public String getCheckType() {
        return CHECK_TYPE;
    }

    @Override
    public boolean isEnabled() {
        return true;
    }

    @Override
    public boolean isEnforced() {
        return true;
    }

    @Override
    public PublishCheck.Result check(Context context) {
        var path = context.extensionFile().getPath();
        try (var zipFile = new ZipFile(path.toFile())) {
            // First, as it bounds the time the other checks need to normalize a name.
            if (zipFile.stream().anyMatch(entry -> hasOverlongSegment(entry.getName()))) {
                return PublishCheck.Result.fail(UNSAFE_PATH_RULE, UNSAFE_PATH_MESSAGE);
            }
            return checkForExtraFields(zipFile).and(checkForDuplicateEntries(zipFile))
                    .and(checkForUnsafePaths(zipFile))
                    .and(checkCentralDirectory(path, zipFile.size()));
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to read extension zip file", e);
        }
    }

    // No common file system can store a longer name.
    private static boolean hasOverlongSegment(String name) {
        return Arrays.stream(name.split("[/\\\\]")).anyMatch(segment -> segment.length() > MAX_SEGMENT_LEN);
    }

    private PublishCheck.Result checkForExtraFields(ZipFile zipFile) {
        var entries = zipFile.entries();
        while (entries.hasMoreElements()) {
            if (entries.nextElement().getExtra() != null) {
                return PublishCheck.Result.fail(EXTRA_FIELDS_RULE, EXTRA_FIELDS_MESSAGE);
            }
        }
        return PublishCheck.Result.pass();
    }

    private PublishCheck.Result checkForDuplicateEntries(ZipFile zipFile) {
        var seen = new HashSet<String>();
        var entries = zipFile.entries();
        while (entries.hasMoreElements()) {
            var name = entries.nextElement().getName();
            if (!seen.add(extractedPath(name))) {
                return PublishCheck.Result.fail(DUPLICATE_ENTRIES_RULE, DUPLICATE_ENTRIES_MESSAGE);
            }
        }
        return PublishCheck.Result.pass();
    }

    /**
     * Returns a key that is equal for all names an editor may extract to the same file: yauzl turns backslashes
     * into slashes, Windows ignores trailing dots and spaces, and Windows and macOS ignore case.
     */
    private static String extractedPath(String name) {
        var path = Path.of(name.replace('\\', '/')).normalize().toString()
                // The lookbehind keeps this linear for a long run of dots.
                .replaceAll("(?<![. ])[. ]++(?=/|$)", "")
                .replaceAll("/+", "/");
        // Every step is needed: decomposed letters change case like plain ones, the capital sharp s only folds when
        // lowered first, and the long s only when raised first.
        path = Normalizer.normalize(path, Normalizer.Form.NFD)
                .toLowerCase(Locale.ROOT)
                .toUpperCase(Locale.ROOT)
                .toLowerCase(Locale.ROOT);
        path = Normalizer.normalize(path, Normalizer.Form.NFC);
        // VS Code strips the prefix "extension" from this name as well.
        return path.equals("extension.vsixmanifest") ? "extension/.vsixmanifest" : path;
    }

    private PublishCheck.Result checkForUnsafePaths(ZipFile zipFile) {
        var entries = zipFile.entries();
        while (entries.hasMoreElements()) {
            var name = entries.nextElement().getName();
            if (!ArchiveUtil.isSafePath(name) || isOutsideExtensionFolder(name)
                    || WINDOWS_SHORT_NAME.matcher(extractedPath(name)).find()) {
                return PublishCheck.Result.fail(UNSAFE_PATH_RULE, UNSAFE_PATH_MESSAGE);
            }
        }
        return PublishCheck.Result.pass();
    }

    // VS Code strips the prefix "extension" without requiring a slash, so extensionfoo.js is extracted as foo.js.
    private static boolean isOutsideExtensionFolder(String name) {
        return name.startsWith("extension")
                && !name.replace('\\', '/').startsWith("extension/")
                && !name.equals("extension.vsixmanifest");
    }

    /**
     * Rejects archives whose end records, ZIP64 record and central directory are not mutually consistent, since zip
     * readers resolve such inconsistencies differently.
     */
    static PublishCheck.Result checkCentralDirectory(Path path, long expectedEntries) throws IOException {
        var fail = PublishCheck.Result.fail(AMBIGUOUS_DIRECTORY_RULE, AMBIGUOUS_DIRECTORY_MESSAGE);
        try (var channel = FileChannel.open(path)) {
            var size = channel.size();
            var tailLength = (int) Math.min(size, EOCD_LEN + MAX_COMMENT_LEN);
            var tailStart = size - tailLength;
            var tail = read(channel, tailStart, tailLength);
            var eocd = tailLength - EOCD_LEN;
            while (eocd >= 0 && tail.getInt(eocd) != EOCD_SIG) {
                eocd--;
            }
            // The end record must end the file.
            if (eocd < 0 || eocd + EOCD_LEN + Short.toUnsignedInt(tail.getShort(eocd + 20)) != tailLength) {
                return fail;
            }

            var eocdPos = tailStart + eocd;
            var entries = Short.toUnsignedLong(tail.getShort(eocd + 10));
            var cdSize = Integer.toUnsignedLong(tail.getInt(eocd + 12));
            var cdOffset = Integer.toUnsignedLong(tail.getInt(eocd + 16));
            var cdEnd = eocdPos;
            if (eocdPos >= ZIP64_LOCATOR_LEN
                    && read(channel, eocdPos - ZIP64_LOCATOR_LEN, 4).getInt(0) == ZIP64_LOCATOR_SIG) {
                var zip64Pos = read(channel, eocdPos - ZIP64_LOCATOR_LEN + 8, 8).getLong(0);
                if (zip64Pos < 0 || zip64Pos > eocdPos - ZIP64_LOCATOR_LEN - ZIP64_EOCD_LEN) {
                    return fail;
                }
                var zip64 = read(channel, zip64Pos, ZIP64_EOCD_LEN);
                var zip64Entries = zip64.getLong(32);
                var zip64CdSize = zip64.getLong(40);
                var zip64CdOffset = zip64.getLong(48);
                if (zip64.getInt(0) != ZIP64_EOCD_SIG
                        || !agrees(entries, 0xFFFFL, zip64Entries)
                        || !agrees(cdSize, 0xFFFFFFFFL, zip64CdSize)
                        || !agrees(cdOffset, 0xFFFFFFFFL, zip64CdOffset)
                        || zip64CdSize < 0 || zip64CdOffset < 0) {
                    return fail;
                }
                entries = zip64Entries;
                cdSize = zip64CdSize;
                cdOffset = zip64CdOffset;
                cdEnd = zip64Pos;
            }
            // The directory must end at its end record and hold exactly the stored number of entries.
            if (cdOffset + cdSize != cdEnd || entries != expectedEntries) {
                return fail;
            }
            // Mapped, as entry comments can make the directory nearly as large as the file.
            try (var arena = Arena.ofConfined()) {
                var directory = channel.map(FileChannel.MapMode.READ_ONLY, cdOffset, cdSize, arena).asByteBuffer();
                return hasAmbiguousName(directory.order(ByteOrder.LITTLE_ENDIAN)) ? fail : PublishCheck.Result.pass();
            }
        }
    }

    // Without the UTF-8 flag yauzl decodes a name as CP437 and ZipFile as UTF-8, which agree on printable ASCII only.
    private static boolean hasAmbiguousName(ByteBuffer directory) {
        var pos = 0;
        while (pos < directory.limit()) {
            var nameStart = pos + CEN_LEN;
            var nameEnd = nameStart + Short.toUnsignedInt(directory.getShort(pos + 28));
            if ((directory.getShort(pos + 8) & UTF8_FLAG) == 0) {
                for (var i = nameStart; i < nameEnd; i++) {
                    if (directory.get(i) < ' ' || directory.get(i) == 0x7F) {
                        return true;
                    }
                }
            }
            pos = nameEnd + Short.toUnsignedInt(directory.getShort(pos + 30))
                    + Short.toUnsignedInt(directory.getShort(pos + 32));
        }
        return false;
    }

    // A classic field holding its overflow marker defers to the ZIP64 value.
    private static boolean agrees(long classic, long overflow, long zip64) {
        return classic == overflow || classic == zip64;
    }

    private static ByteBuffer read(FileChannel channel, long position, int length) throws IOException {
        var buffer = ByteBuffer.allocate(length).order(ByteOrder.LITTLE_ENDIAN);
        while (buffer.hasRemaining()) {
            if (channel.read(buffer, position + buffer.position()) < 0) {
                throw new EOFException();
            }
        }
        return buffer.flip();
    }
}
