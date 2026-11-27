package com.jredis.observability;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/**
 * Redis-compatible bounded ring buffer recording commands exceeding
 * the configured execution threshold (in microseconds).
 */
public class SlowLog {

    public record Entry(
            long id,
            long timestampSeconds,
            long durationMicros,
            List<String> args,
            String clientAddress,
            String clientName
    ) {
    }

    private final Deque<Entry> entries = new ArrayDeque<>();
    private long nextId = 0;
    private long thresholdMicros;
    private int maxLen;

    public SlowLog(long thresholdMicros, int maxLen) {
        this.thresholdMicros = thresholdMicros;
        this.maxLen = Math.max(0, maxLen);
    }

    public void recordIfSlow(long durationMicros, List<String> args, String clientAddress, String clientName) {
        if (thresholdMicros < 0 || maxLen <= 0 || durationMicros < thresholdMicros) {
            return;
        }
        long id = nextId++;
        long tsSec = System.currentTimeMillis() / 1000L;
        List<String> truncatedArgs = truncateArgs(args);
        Entry entry = new Entry(
                id,
                tsSec,
                durationMicros,
                truncatedArgs,
                clientAddress != null ? clientAddress : "",
                clientName != null ? clientName : ""
        );
        entries.addFirst(entry);
        while (entries.size() > maxLen) {
            entries.removeLast();
        }
    }

    private static List<String> truncateArgs(List<String> args) {
        if (args == null || args.isEmpty()) {
            return List.of();
        }
        int limit = Math.min(args.size(), 32);
        List<String> copy = new ArrayList<>(limit);
        for (int i = 0; i < limit; i++) {
            String arg = args.get(i);
            if (arg == null) {
                copy.add("");
            } else if (arg.length() > 128) {
                copy.add(arg.substring(0, 128) + "... (" + (arg.length() - 128) + " more bytes)");
            } else {
                copy.add(arg);
            }
        }
        return List.copyOf(copy);
    }

    public List<Entry> get(int count) {
        if (count <= 0 || entries.isEmpty()) {
            return List.of();
        }
        List<Entry> result = new ArrayList<>(Math.min(count, entries.size()));
        int i = 0;
        for (Entry e : entries) {
            if (i++ >= count) break;
            result.add(e);
        }
        return result;
    }

    public List<Entry> getAll() {
        return new ArrayList<>(entries);
    }

    public int len() {
        return entries.size();
    }

    public void reset() {
        entries.clear();
    }

    public long getThresholdMicros() {
        return thresholdMicros;
    }

    public void setThresholdMicros(long thresholdMicros) {
        this.thresholdMicros = thresholdMicros;
    }

    public int getMaxLen() {
        return maxLen;
    }

    public void setMaxLen(int maxLen) {
        this.maxLen = Math.max(0, maxLen);
        while (entries.size() > this.maxLen) {
            entries.removeLast();
        }
    }
}
