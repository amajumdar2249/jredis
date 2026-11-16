package com.jredis.protocol;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * High-performance streaming parser for the RESP2 (REdis Serialization Protocol)
 * and legacy inline Redis commands.
 *
 * Designed for non-blocking Java NIO socket channels. If a ByteBuffer contains
 * a partial packet, the parser restores the buffer position and returns {@code null},
 * allowing the caller to read more bytes into the buffer and retry.
 */
public final class RespParser {

    private static final byte CR = '\r';
    private static final byte LF = '\n';

    private RespParser() {
    }

    /**
     * Parses the next {@link RespValue} from the provided {@link ByteBuffer}.
     *
     * @param buf the buffer containing incoming network bytes.
     * @return the parsed {@link RespValue}, or {@code null} if the buffer does not
     *         yet contain a full, well-formed RESP packet.
     */
    public static RespValue parse(ByteBuffer buf) {
        if (buf == null || !buf.hasRemaining()) {
            return null;
        }

        int mark = buf.position();
        byte prefix = buf.get();

        try {
            switch (prefix) {
                case '+': // Simple String
                    return parseSimpleString(buf, mark);
                case '-': // Error
                    return parseError(buf, mark);
                case ':': // Integer
                    return parseInteger(buf, mark);
                case '$': // Bulk String
                    return parseBulkString(buf, mark);
                case '*': // Array
                    return parseArray(buf, mark);
                default:
                    // Fall back to inline command parser (e.g. "PING\r\n")
                    buf.position(mark);
                    return parseInlineCommand(buf, mark);
            }
        } catch (IncompletePacketException e) {
            buf.position(mark);
            return null;
        }
    }

    private static RespValue parseSimpleString(ByteBuffer buf, int mark) throws IncompletePacketException {
        String line = readLine(buf);
        return RespValue.simpleString(line);
    }

    private static RespValue parseError(ByteBuffer buf, int mark) throws IncompletePacketException {
        String line = readLine(buf);
        return RespValue.error(line);
    }

    private static RespValue parseInteger(ByteBuffer buf, int mark) throws IncompletePacketException {
        String line = readLine(buf);
        try {
            long val = Long.parseLong(line);
            return RespValue.integer(val);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Protocol error: invalid integer " + line);
        }
    }

    private static RespValue parseBulkString(ByteBuffer buf, int mark) throws IncompletePacketException {
        String lengthLine = readLine(buf);
        int length;
        try {
            length = Integer.parseInt(lengthLine);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Protocol error: invalid bulk string length " + lengthLine);
        }

        if (length == -1) {
            return RespValue.nullBulkString();
        }

        if (length < 0) {
            throw new IllegalArgumentException("Protocol error: negative bulk string length " + length);
        }

        // Need `length` bytes + 2 bytes for \r\n
        if (buf.remaining() < length + 2) {
            throw new IncompletePacketException();
        }

        byte[] data = new byte[length];
        buf.get(data);

        byte cr = buf.get();
        byte lf = buf.get();
        if (cr != CR || lf != LF) {
            throw new IllegalArgumentException("Protocol error: missing CRLF after bulk string data");
        }

        return RespValue.bulkString(data);
    }

    private static RespValue parseArray(ByteBuffer buf, int mark) throws IncompletePacketException {
        String countLine = readLine(buf);
        int count;
        try {
            count = Integer.parseInt(countLine);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Protocol error: invalid array count " + countLine);
        }

        if (count == -1) {
            return RespValue.nullArray();
        }

        if (count < 0) {
            throw new IllegalArgumentException("Protocol error: negative array count " + count);
        }

        List<RespValue> elements = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            RespValue elem = parse(buf);
            if (elem == null) {
                throw new IncompletePacketException();
            }
            elements.add(elem);
        }

        return RespValue.array(elements);
    }

    private static RespValue parseInlineCommand(ByteBuffer buf, int mark) throws IncompletePacketException {
        String line = readLine(buf);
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

    private static String readLine(ByteBuffer buf) throws IncompletePacketException {
        int start = buf.position();
        boolean foundCr = false;

        while (buf.hasRemaining()) {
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

        throw new IncompletePacketException();
    }

    private static List<String> parseInlineTokens(String line) {
        List<String> tokens = new ArrayList<>();
        if (line == null || line.isBlank()) {
            return tokens;
        }

        StringBuilder current = new StringBuilder();
        boolean inQuotes = false;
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
                    quoteChar = c;
                } else if (Character.isWhitespace(c)) {
                    if (current.length() > 0) {
                        tokens.add(current.toString());
                        current.setLength(0);
                    }
                } else {
                    current.append(c);
                }
            }
        }

        if (current.length() > 0) {
            tokens.add(current.toString());
        }

        return tokens;
    }

    private static class IncompletePacketException extends Exception {
    }
}
