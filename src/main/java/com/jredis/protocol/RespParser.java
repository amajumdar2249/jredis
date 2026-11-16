package com.jredis.protocol;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * High-performance, streaming non-blocking parser for RESP2 protocol.
 * Capable of parsing partial packets and handling command pipelining.
 * Also supports inline commands for telnet / raw socket compatibility.
 */
public class RespParser {

    /**
     * Parses the next complete RespValue from the provided ByteBuffer.
     * If the buffer does not contain a complete value, resets the buffer's position
     * to the start of this parse attempt and returns null.
     *
     * @param buffer the readable ByteBuffer
     * @return the parsed RespValue, or null if more data is required
     */
    public static RespValue parse(ByteBuffer buffer) {
        if (buffer == null || !buffer.hasRemaining()) {
            return null;
        }

        int startPos = buffer.position();
        byte prefixByte = buffer.get();
        char prefix = (char) prefixByte;

        switch (prefix) {
            case '+': { // Simple String
                String line = readLine(buffer);
                if (line == null) {
                    buffer.position(startPos);
                    return null;
                }
                return RespValue.simpleString(line);
            }
            case '-': { // Error
                String line = readLine(buffer);
                if (line == null) {
                    buffer.position(startPos);
                    return null;
                }
                return RespValue.error(line);
            }
            case ':': { // Integer
                String line = readLine(buffer);
                if (line == null) {
                    buffer.position(startPos);
                    return null;
                }
                try {
                    long val = Long.parseLong(line);
                    return RespValue.integer(val);
                } catch (NumberFormatException e) {
                    buffer.position(startPos);
                    throw new IllegalArgumentException("Invalid RESP integer: " + line, e);
                }
            }
            case '$': { // Bulk String
                String line = readLine(buffer);
                if (line == null) {
                    buffer.position(startPos);
                    return null;
                }
                int len;
                try {
                    len = Integer.parseInt(line);
                } catch (NumberFormatException e) {
                    buffer.position(startPos);
                    throw new IllegalArgumentException("Invalid RESP bulk string length: " + line, e);
                }

                if (len == -1) {
                    return RespValue.nullBulkString();
                }
                if (len < -1) {
                    buffer.position(startPos);
                    throw new IllegalArgumentException("Negative RESP bulk string length: " + len);
                }

                // Needs len bytes + 2 bytes for \r\n
                if (buffer.remaining() < len + 2) {
                    buffer.position(startPos);
                    return null;
                }

                byte[] data = new byte[len];
                buffer.get(data);

                byte cr = buffer.get();
                byte lf = buffer.get();
                if (cr != '\r' || lf != '\n') {
                    buffer.position(startPos);
                    throw new IllegalArgumentException("Expected CRLF after bulk string payload");
                }

                return RespValue.bulkString(data);
            }
            case '*': { // Array
                String line = readLine(buffer);
                if (line == null) {
                    buffer.position(startPos);
                    return null;
                }
                int count;
                try {
                    count = Integer.parseInt(line);
                } catch (NumberFormatException e) {
                    buffer.position(startPos);
                    throw new IllegalArgumentException("Invalid RESP array count: " + line, e);
                }

                if (count == -1) {
                    return RespValue.nullArray();
                }
                if (count == 0) {
                    return RespValue.emptyArray();
                }
                if (count < -1) {
                    buffer.position(startPos);
                    throw new IllegalArgumentException("Negative RESP array count: " + count);
                }

                List<RespValue> elements = new ArrayList<>(count);
                for (int i = 0; i < count; i++) {
                    RespValue elem = parse(buffer);
                    if (elem == null) {
                        // Incomplete array payload: rewind to the start of the array
                        buffer.position(startPos);
                        return null;
                    }
                    elements.add(elem);
                }
                return RespValue.array(elements);
            }
            default: {
                // Inline command fallback (e.g. "PING\r\n" or "SET a b\r\n")
                buffer.position(startPos);
                String line = readLine(buffer);
                if (line == null) {
                    buffer.position(startPos);
                    return null;
                }
                String trimmed = line.trim();
                if (trimmed.isEmpty()) {
                    // Empty inline command, retry next
                    return parse(buffer);
                }
                String[] tokens = splitInlineCommand(trimmed);
                List<RespValue> elements = new ArrayList<>(tokens.length);
                for (String token : tokens) {
                    elements.add(RespValue.bulkString(token));
                }
                return RespValue.array(elements);
            }
        }
    }

    /**
     * Reads a line ending with \r\n or \n from the buffer without moving position if line is incomplete.
     */
    private static String readLine(ByteBuffer buffer) {
        int initialPos = buffer.position();
        int limit = buffer.limit();
        int endPos = -1;
        boolean hasCr = false;

        for (int i = initialPos; i < limit; i++) {
            byte b = buffer.get(i);
            if (b == '\n') {
                endPos = i;
                if (i > initialPos && buffer.get(i - 1) == '\r') {
                    hasCr = true;
                }
                break;
            }
        }

        if (endPos == -1) {
            return null;
        }

        int length = hasCr ? (endPos - 1 - initialPos) : (endPos - initialPos);
        byte[] lineBytes = new byte[length];
        buffer.get(lineBytes);

        // Skip the newline bytes
        if (hasCr) {
            buffer.get(); // \r
            buffer.get(); // \n
        } else {
            buffer.get(); // \n
        }

        return new String(lineBytes, StandardCharsets.UTF_8);
    }

    /**
     * Splits an inline command string by whitespace, respecting simple quoted strings.
     */
    private static String[] splitInlineCommand(String line) {
        List<String> tokens = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean inQuote = false;
        char quoteChar = 0;

        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (inQuote) {
                if (c == quoteChar) {
                    inQuote = false;
                } else {
                    current.append(c);
                }
            } else {
                if (c == '\'' || c == '"') {
                    inQuote = true;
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
        return tokens.toArray(new String[0]);
    }
}
