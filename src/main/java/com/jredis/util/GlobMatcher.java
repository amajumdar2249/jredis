package com.jredis.util;

import java.nio.charset.StandardCharsets;

/**
 * Safe iterative Redis glob pattern matcher supporting {@code *}, {@code ?},
 * character classes ({@code [abc]}, {@code [a-z]}, {@code [^a]}, {@code [!a]}),
 * and backslash escapes ({@code \*}, {@code \?}, {@code \[}, {@code \\}).
 *
 * <p>Uses O(1) space without regex compilation or recursion, immune to ReDoS
 * and {@link StackOverflowError}, with an explicit step ceiling.
 */
public final class GlobMatcher {

    public static final int DEFAULT_MAX_STEPS = 1_000_000;

    private GlobMatcher() {
    }

    public static boolean matches(String pattern, String text) {
        if (pattern == null || text == null) {
            return false;
        }
        return matches(pattern.getBytes(StandardCharsets.UTF_8), text.getBytes(StandardCharsets.UTF_8));
    }

    public static boolean matches(byte[] pattern, byte[] text) {
        return matches(pattern, text, DEFAULT_MAX_STEPS);
    }

    public static boolean matches(byte[] pattern, byte[] text, int maxSteps) {
        if (pattern == null || text == null || maxSteps <= 0) {
            return false;
        }

        int pLen = pattern.length;
        int tLen = text.length;
        int p = 0;
        int t = 0;
        int starPat = -1;
        int starText = -1;
        int[] steps = {0};

        while (t < tLen) {
            if (++steps[0] > maxSteps) {
                return false;
            }

            if (p < pLen) {
                byte pc = pattern[p];
                if (pc == '*') {
                    while (p < pLen && pattern[p] == '*') {
                        p++;
                    }
                    if (p == pLen) {
                        return true;
                    }
                    starPat = p;
                    starText = t;
                    continue;
                } else if (pc == '?') {
                    p++;
                    t++;
                    continue;
                } else if (pc == '\\') {
                    if (p + 1 < pLen) {
                        p++;
                        if (pattern[p] == text[t]) {
                            p++;
                            t++;
                            continue;
                        }
                    } else if (text[t] == '\\') {
                        p++;
                        t++;
                        continue;
                    }
                } else if (pc == '[') {
                    int closeIdx = findClosingBracket(pattern, p + 1, steps, maxSteps);
                    if (steps[0] > maxSteps) {
                        return false;
                    }
                    if (closeIdx != -1) {
                        boolean classMatch = matchesCharClass(pattern, p + 1, closeIdx, text[t], steps, maxSteps);
                        if (steps[0] > maxSteps) {
                            return false;
                        }
                        if (classMatch) {
                            p = closeIdx + 1;
                            t++;
                            continue;
                        }
                    } else if (text[t] == '[') {
                        // Unclosed '[' treated as literal '['
                        p++;
                        t++;
                        continue;
                    }
                } else if (pc == text[t]) {
                    p++;
                    t++;
                    continue;
                }
            }

            if (starPat != -1) {
                p = starPat;
                t = ++starText;
            } else {
                return false;
            }
        }

        while (p < pLen && pattern[p] == '*') {
            p++;
        }

        return p == pLen;
    }

    private static int findClosingBracket(byte[] pattern, int start, int[] steps, int maxSteps) {
        int i = start;
        if (i < pattern.length && (pattern[i] == '^' || pattern[i] == '!')) {
            i++;
        }
        // Leading ']' right after '[' or '[^' is literal in POSIX/Redis globs
        if (i < pattern.length && pattern[i] == ']') {
            i++;
        }
        while (i < pattern.length) {
            if (++steps[0] > maxSteps) {
                return -1;
            }
            if (pattern[i] == '\\' && i + 1 < pattern.length) {
                i += 2;
                continue;
            }
            if (pattern[i] == ']') {
                return i;
            }
            i++;
        }
        return -1;
    }

    private static boolean matchesCharClass(byte[] pattern, int start, int end, byte ch, int[] steps, int maxSteps) {
        boolean negate = false;
        int i = start;
        if (i < end && (pattern[i] == '^' || pattern[i] == '!')) {
            negate = true;
            i++;
        }

        int target = ch & 0xFF;
        boolean matched = false;

        while (i < end) {
            if (++steps[0] > maxSteps) {
                return false;
            }
            int c1;
            if (pattern[i] == '\\' && i + 1 < end) {
                c1 = pattern[i + 1] & 0xFF;
                i += 2;
            } else {
                c1 = pattern[i] & 0xFF;
                i++;
            }

            if (i + 1 < end && pattern[i] == '-') {
                int rangeStart = c1;
                int c2;
                if (pattern[i + 1] == '\\' && i + 2 < end) {
                    c2 = pattern[i + 2] & 0xFF;
                    i += 3;
                } else {
                    c2 = pattern[i + 1] & 0xFF;
                    i += 2;
                }
                int low = Math.min(rangeStart, c2);
                int high = Math.max(rangeStart, c2);
                if (target >= low && target <= high) {
                    matched = true;
                }
            } else {
                if (target == c1) {
                    matched = true;
                }
            }
        }

        return negate != matched;
    }
}
