package com.jredis.protocol;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * Serializer for RESP2 data structures to byte representations.
 */
public class RespSerializer {
    private static final byte[] CRLF = "\r\n".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] NULL_BULK_BYTES = "$-1\r\n".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] NULL_ARRAY_BYTES = "*-1\r\n".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] EMPTY_ARRAY_BYTES = "*0\r\n".getBytes(StandardCharsets.US_ASCII);

    public static byte[] serialize(RespValue value) {
        if (value == null) {
            return NULL_BULK_BYTES;
        }

        ByteArrayOutputStream out = new ByteArrayOutputStream(64);
        try {
            writeToStream(value, out);
        } catch (IOException e) {
            throw new RuntimeException("Serialization error", e);
        }
        return out.toByteArray();
    }

    public static ByteBuffer serializeToByteBuffer(RespValue value) {
        return ByteBuffer.wrap(serialize(value));
    }

    private static void writeToStream(RespValue value, ByteArrayOutputStream out) throws IOException {
        if (value == null || value.isNull()) {
            if (value != null && value.getType() == RespType.ARRAY) {
                out.write(NULL_ARRAY_BYTES);
            } else {
                out.write(NULL_BULK_BYTES);
            }
            return;
        }

        switch (value.getType()) {
            case SIMPLE_STRING:
                out.write('+');
                out.write(sanitizeInlineLine(value.asString()).getBytes(StandardCharsets.UTF_8));
                out.write(CRLF);
                break;
            case ERROR:
                out.write('-');
                out.write(sanitizeInlineLine(value.asString()).getBytes(StandardCharsets.UTF_8));
                out.write(CRLF);
                break;
            case INTEGER:
                out.write(':');
                out.write(Long.toString(value.asLong()).getBytes(StandardCharsets.US_ASCII));
                out.write(CRLF);
                break;
            case BULK_STRING:
                byte[] data = value.asBytes();
                out.write('$');
                out.write(Integer.toString(data.length).getBytes(StandardCharsets.US_ASCII));
                out.write(CRLF);
                out.write(data);
                out.write(CRLF);
                break;
            case ARRAY:
                List<RespValue> list = value.asArray();
                if (list == null) {
                    out.write(NULL_ARRAY_BYTES);
                } else if (list.isEmpty()) {
                    out.write(EMPTY_ARRAY_BYTES);
                } else {
                    out.write('*');
                    out.write(Integer.toString(list.size()).getBytes(StandardCharsets.US_ASCII));
                    out.write(CRLF);
                    for (RespValue item : list) {
                        writeToStream(item, out);
                    }
                }
                break;
        }
    }

    private static String sanitizeInlineLine(String s) {
        if (s == null || (s.indexOf('\r') < 0 && s.indexOf('\n') < 0)) {
            return s == null ? "" : s;
        }
        return s.replace('\r', ' ').replace('\n', ' ');
    }
}
