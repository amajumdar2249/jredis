package com.jredis.protocol;

import com.jredis.util.RedisNumbers;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * High-performance streaming parser for the RESP2 (REdis Serialization Protocol)
 * and legacy inline Redis commands.
 *
 * Designed for non-blocking Java NIO socket channels. If a ByteBuffer contains
 * a partial packet, the parser restores the buffer position and returns {@code null},
 * allowing the caller to read more bytes into the buffer and retry.
 *
 * Hardened against oversized allocations, negative counts, and cross-protocol attacks.
 */
public final class RespParser {

    private static final byte CR = '\r';
    private static final byte LF = '\n';

    public static final int DEFAULT_MAX_BULK_LENGTH = 512 * 1024 * 1024; // 512 MB
    public static final int DEFAULT_MAX_MULTIBULK_COUNT = 1024 * 1024;     // 1,048,576
    public static final int DEFAULT_MAX_INLINE_LENGTH = 64 * 1024;         // 64 KB
    public static final int DEFAULT_MAX_NESTING_DEPTH = 32;

    private RespParser() {
    }

    /**
     * Parses the next {@link RespValue} from the provided {@link ByteBuffer} using default limits.
     */
    public static RespValue parse(ByteBuffer buf) {
        return parse(buf, DEFAULT_MAX_BULK_LENGTH, DEFAULT_MAX_MULTIBULK_COUNT, DEFAULT_MAX_INLINE_LENGTH);
    }

    /**
     * Parses the next {@link RespValue} from the provided {@link ByteBuffer} with explicit limits.
     *
     * @param buf incoming byte buffer
     * @param maxBulkLength maximum allowed bulk string size in bytes
     * @param maxMultiBulkCount maximum allowed array elements
     * @param maxInlineLength maximum allowed inline command line length in bytes
     * @return parsed RespValue, or {@code null} if buffer has only a partial packet
     * @throws ProtocolException if stream violates RESP protocol or security limits
     */
    public static RespValue parse(ByteBuffer buf, int maxBulkLength, int maxMultiBulkCount, int maxInlineLength) {
        return parse(buf, maxBulkLength, maxMultiBulkCount, maxInlineLength, 0);
    }

    private static RespValue parse(ByteBuffer buf, int maxBulkLength, int maxMultiBulkCount, int maxInlineLength, int depth) {
        if (buf == null || !buf.hasRemaining()) {
            return null;
        }
        if (depth > DEFAULT_MAX_NESTING_DEPTH) {
            throw new ProtocolException("array nesting depth exceeds limit");
        }

        int mark = buf.position();
        byte prefix = buf.get();

        try {
            switch (prefix) {
                case '+': // Simple String
                    return parseSimpleString(buf, mark, maxInlineLength);
                case '-': // Error
                    return parseError(buf, mark, maxInlineLength);
                case ':': // Integer
                    return parseInteger(buf, mark, maxInlineLength);
                case '$': // Bulk String
                    return parseBulkString(buf, mark, maxBulkLength);
                case '*': // Array
                    return parseArray(buf, mark, maxBulkLength, maxMultiBulkCount, maxInlineLength, depth);
                default:
                    // Fall back to inline command parser (e.g. "PING\r\n")
                    buf.position(mark);
                    return parseInlineCommand(buf, mark, maxInlineLength);
            }
        } catch (IncompletePacketException e) {
            buf.position(mark);
            return null;
        }
    }

    private static RespValue parseSimpleString(ByteBuffer buf, int mark, int maxInlineLength) throws IncompletePacketException {
        String line = readLine(buf, maxInlineLength);
        return RespValue.simpleString(line);
    }

    private static RespValue parseError(ByteBuffer buf, int mark, int maxInlineLength) throws IncompletePacketException {
        String line = readLine(buf, maxInlineLength);
        return RespValue.error(line);
    }

    private static RespValue parseInteger(ByteBuffer buf, int mark, int maxInlineLength) throws IncompletePacketException {
        String line = readLine(buf, maxInlineLength);
        try {
            long val = RedisNumbers.parseStrictLong(line);
            return RespValue.integer(val);
        } catch (NumberFormatException e) {
            throw new ProtocolException("invalid integer " + line);
        }
    }

    private static RespValue parseBulkString(ByteBuffer buf, int mark, int maxBulkLength) throws IncompletePacketException {
        String lengthLine = readLine(buf, 64);
        int length;
        try {
            length = RedisNumbers.parseStrictInt(lengthLine);
        } catch (NumberFormatException e) {
            throw new ProtocolException("invalid bulk string length " + lengthLine);
        }

        if (length == -1) {
            return RespValue.nullBulkString();
        }

        if (length < 0) {
            throw new ProtocolException("negative bulk string length " + length);
        }

        if (length > maxBulkLength) {
            throw new ProtocolException("bulk string length exceeds limit " + length);
        }

        // Need `length` bytes + 2 bytes for \r\n
        // Do not pre-allocate up front; ensure all bytes arrived before allocating
        if ((long) buf.remaining() < (long) length + 2L) {
            throw new IncompletePacketException();
        }

        byte[] data = new byte[length];
        buf.get(data);

        byte cr = buf.get();
        byte lf = buf.get();
        if (cr != CR || lf != LF) {
            throw new ProtocolException("missing CRLF after bulk string data");
        }

        return RespValue.bulkString(data);
    }

    private static RespValue parseArray(ByteBuffer buf, int mark, int maxBulkLength, int maxMultiBulkCount, int maxInlineLength, int depth) throws IncompletePacketException {
        String countLine = readLine(buf, 64);
        int count;
        try {
            count = RedisNumbers.parseStrictInt(countLine);
        } catch (NumberFormatException e) {
            throw new ProtocolException("invalid array count " + countLine);
        }

        if (count == -1) {
            return RespValue.nullArray();
        }

        if (count < 0) {
            throw new ProtocolException("negative array count " + count);
        }

        if (count > maxMultiBulkCount) {
            throw new ProtocolException("multibulk count exceeds limit " + count);
        }

        // Do not pre-allocate huge array up front based on client declared count
        List<RespValue> elements = new ArrayList<>(Math.min(count, 128));
        for (int i = 0; i < count; i++) {
            RespValue elem = parse(buf, maxBulkLength, maxMultiBulkCount, maxInlineLength, depth + 1);
            if (elem == null) {
                throw new IncompletePacketException();
            }
            elements.add(elem);
        }

        return RespValue.array(elements);
    }

    private static RespValue parseInlineCommand(ByteBuffer buf, int mark, int maxInlineLength) throws IncompletePacketException {
        String line = readLine(buf, maxInlineLength);
        String upper = line.trim().toUpperCase(Locale.ROOT);
        if (upper.startsWith("POST ") || upper.startsWith("POST\t") || upper.contains("HOST:")) {
            throw new ProtocolException("unhandled request route");
        }
        List<String> tokens = parseInlineTokens(line);
        if (tokens.isEmpty()) {
            return RespValue.emptyArray();
        }

        List<RespValue> elements = new ArrayList<>(tokens.size());
        for (String token : tokens) {
            elements.add(RespValue.bulkString(token));
        }

        return RespValue.array(elements);
    }

    private static String readLine(ByteBuffer buf, int maxLineLength) throws IncompletePacketException {
        int start = buf.position();
        boolean foundCr = false;

        while (buf.hasRemaining()) {
            if (buf.position() - start > maxLineLength) {
                throw new ProtocolException("too big inline request");
            }
            byte b = buf.get();
            if (b == CR) {
                foundCr = true;
            } else if (b == LF && foundCr) {
                int end = buf.position() - 2;
                int len = end - start;
                byte[] lineBytes = new byte[len];
                buf.position(start);
                buf.get(lineBytes);
                buf.position(end + 2); // Skip \r\n
                return new String(lineBytes, StandardCharsets.UTF_8);
            } else {
                foundCr = false;
            }
        }

        if (buf.position() - start > maxLineLength) {
            throw new ProtocolException("too big inline request");
        }

        throw new IncompletePacketException();
    }

    private static List<String> parseInlineTokens(String line) {
        List<String> tokens = new ArrayList<>();
        if (line == null || line.isBlank()) {
            return tokens;
        }

        StringBuilder current = new StringBuilder();
        boolean inQuotes = false;
        boolean hasToken = false;
        char quoteChar = '"';

        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);

            if (inQuotes) {
                if (c == quoteChar) {
                    inQuotes = false;
                } else if (c == '\\' && i + 1 < line.length()) {
                    current.append(line.charAt(++i));
                } else {
                    current.append(c);
                }
            } else {
                if (c == '"' || c == '\'') {
                    inQuotes = true;
                    hasToken = true;
                    quoteChar = c;
                } else if (Character.isWhitespace(c)) {
                    if (hasToken || current.length() > 0) {
                        tokens.add(current.toString());
                        current.setLength(0);
                        hasToken = false;
                    }
                } else {
                    hasToken = true;
                    current.append(c);
                }
            }
        }

        if (inQuotes) {
            throw new ProtocolException("unbalanced quotes in request");
        }

        if (hasToken || current.length() > 0) {
            tokens.add(current.toString());
        }

        return tokens;
    }

    private static class IncompletePacketException extends Exception {
    }

    /**
     * Thrown when incoming bytes violate RESP protocol specifications or limits.
     */
    public static class ProtocolException extends RuntimeException {
        public ProtocolException(String message) {
            super(message);
        }
    }
}
