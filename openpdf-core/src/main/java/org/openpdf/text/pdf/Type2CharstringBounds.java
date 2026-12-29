/*
 * Copyright 2026 OpenPDF
 *
 * Licensed under the LGPL 2.1 or MPL 2.0.
 */
package org.openpdf.text.pdf;

/**
 * Calculates the bounding box of the contours of Type 2 charstrings, the glyph descriptions of a CFF font, as defined
 * in Adobe Technical Note #5177. Hints are skipped. The deprecated accented form of <code>endchar</code> and the
 * arithmetic operators other than <code>div</code> are not supported.
 */
final class Type2CharstringBounds {

    private static final int MAX_CALL_DEPTH = 10;
    private static final int MAX_STACK = 513;

    private final byte[] data;
    private final int[] globalSubrs;
    private final double[] stack = new double[MAX_STACK];
    /**
     * The numbers and operators that are left for all glyphs of the font, so that nested subroutines of a malformed
     * font cannot run for very long.
     */
    private int remainingTokens = 50_000_000;

    private int[] localSubrs;
    private int size;
    private int hints;
    private ContourBounds contours;

    /**
     * @param data        the CFF font
     * @param globalSubrs the offsets of the global subroutines in the font, followed by the end of the last one
     */
    Type2CharstringBounds(byte[] data, int[] globalSubrs) {
        this.data = data;
        this.globalSubrs = globalSubrs;
    }

    /**
     * Calculates the bounding box of a charstring.
     *
     * @param start      the offset of the charstring in the font
     * @param end        the offset of the end of the charstring
     * @param localSubrs the offsets of the local subroutines, followed by the end of the last one
     * @return the box as [llx, lly, urx, ury] in glyph units, or <code>null</code> if the glyph has no contours, is
     * malformed or uses an operator that is not supported
     */
    double[] calculate(int start, int end, int[] localSubrs) {
        this.localSubrs = localSubrs;
        size = 0;
        hints = 0;
        contours = new ContourBounds();
        try {
            execute(start, end, 0);
        } catch (IndexOutOfBoundsException | IllegalArgumentException e) {
            return null;
        }
        return contours.toArray();
    }

    /**
     * @return <code>true</code> if the glyph is complete
     */
    private boolean execute(int start, int end, int depth) {
        int pos = start;
        while (pos < end) {
            int operator = data[pos++] & 0xff;
            countToken();
            if (operator >= 32 || operator == 28) {
                pos = pushNumber(operator, pos);
                continue;
            }
            switch (operator) {
                case 10, 29 -> {
                    if (call(operator == 10 ? localSubrs : globalSubrs, depth)) {
                        return true;
                    }
                }
                case 11 -> {
                    return false;
                }
                case 14 -> {
                    rejectAccent();
                    return true;
                }
                case 1, 3, 18, 23 -> countHints();
                case 19, 20 -> {
                    countHints();
                    pos += (hints + 7) / 8;
                }
                case 12 -> escape(data[pos++]);
                default -> {
                    path(operator);
                    size = 0;
                }
            }
        }
        return false;
    }

    private void countToken() {
        if (--remainingTokens < 0) {
            throw new IllegalArgumentException("Too many operators");
        }
    }

    private void rejectAccent() {
        if (size >= 4) {
            throw new IllegalArgumentException("Accented endchar");
        }
    }

    private void require(int operands) {
        if (size < operands) {
            throw new IllegalArgumentException("Missing operands");
        }
    }

    private int pushNumber(int first, int pos) {
        if (first == 255) {
            int fixed = card16(pos) << 16 | card16(pos + 2);
            stack[size++] = fixed / 65536d;
            return pos + 4;
        }
        int value;
        int next = pos;
        if (first == 28) {
            value = (short) card16(pos);
            next += 2;
        } else if (first <= 246) {
            value = first - 139;
        } else if (first <= 250) {
            value = (first - 247) * 256 + (data[pos] & 0xff) + 108;
            next++;
        } else {
            value = -(first - 251) * 256 - (data[pos] & 0xff) - 108;
            next++;
        }
        stack[size++] = value;
        return next;
    }

    private int card16(int pos) {
        return (data[pos] & 0xff) << 8 | data[pos + 1] & 0xff;
    }

    private void countHints() {
        hints += size / 2;
        size = 0;
    }

    private boolean call(int[] subrs, int depth) {
        if (depth == MAX_CALL_DEPTH) {
            throw new IllegalArgumentException("Subroutines are nested too deep");
        }
        int subr = (int) stack[--size] + bias(subrs.length - 1);
        return execute(subrs[subr], subrs[subr + 1], depth + 1);
    }

    private static int bias(int subrs) {
        if (subrs < 1240) {
            return 107;
        }
        return subrs < 33900 ? 1131 : 32768;
    }

    private void path(int operator) {
        switch (operator) {
            case 4 -> contours.move(0, stack[size - 1]);
            case 21 -> contours.move(stack[size - 2], stack[size - 1]);
            case 22 -> contours.move(stack[size - 1], 0);
            case 5 -> lines(0, size);
            case 6 -> alternatingLines(true);
            case 7 -> alternatingLines(false);
            case 8 -> curves(0, size);
            case 24 -> {
                curves(0, size - 2);
                lines(size - 2, size);
            }
            case 25 -> {
                lines(0, size - 6);
                curves(size - 6, size);
            }
            case 26 -> verticalCurves();
            case 27 -> horizontalCurves();
            case 30 -> alternatingCurves(false);
            case 31 -> alternatingCurves(true);
            default -> throw new IllegalArgumentException("Unsupported operator " + operator);
        }
    }

    private void escape(int operator) {
        double[] s = stack;
        switch (operator) {
            case 0 -> {
                // dotsection, a deprecated hint
            }
            case 12 -> {
                s[size - 2] /= s[size - 1];
                size--;
                return;
            }
            case 34 -> {
                require(7);
                contours.curve(s[0], 0, s[1], s[2], s[3], 0);
                contours.curve(s[4], 0, s[5], -s[2], s[6], 0);
            }
            case 35 -> {
                require(12);
                curves(0, 12);
            }
            case 36 -> {
                require(9);
                contours.curve(s[0], s[1], s[2], s[3], s[4], 0);
                contours.curve(s[5], 0, s[6], s[7], s[8], -(s[1] + s[3] + s[7]));
            }
            case 37 -> {
                require(11);
                double dx = s[0] + s[2] + s[4] + s[6] + s[8];
                double dy = s[1] + s[3] + s[5] + s[7] + s[9];
                boolean horizontal = Math.abs(dx) > Math.abs(dy);
                curves(0, 6);
                contours.curve(s[6], s[7], s[8], s[9], horizontal ? s[10] : -dx, horizontal ? -dy : s[10]);
            }
            default -> throw new IllegalArgumentException("Unsupported operator 12 " + operator);
        }
        size = 0;
    }

    private void lines(int from, int to) {
        for (int i = from; i + 2 <= to; i += 2) {
            contours.line(stack[i], stack[i + 1]);
        }
    }

    private void alternatingLines(boolean horizontal) {
        for (int i = 0; i < size; i++) {
            boolean alongX = horizontal == (i % 2 == 0);
            contours.line(alongX ? stack[i] : 0, alongX ? 0 : stack[i]);
        }
    }

    private void curves(int from, int to) {
        double[] s = stack;
        for (int i = from; i + 6 <= to; i += 6) {
            contours.curve(s[i], s[i + 1], s[i + 2], s[i + 3], s[i + 4], s[i + 5]);
        }
    }

    private void verticalCurves() {
        double[] s = stack;
        int i = size % 4 == 0 ? 0 : 1;
        double dx = i == 0 ? 0 : s[0];
        for (; i + 4 <= size; i += 4) {
            contours.curve(dx, s[i], s[i + 1], s[i + 2], 0, s[i + 3]);
            dx = 0;
        }
    }

    private void horizontalCurves() {
        double[] s = stack;
        int i = size % 4 == 0 ? 0 : 1;
        double dy = i == 0 ? 0 : s[0];
        for (; i + 4 <= size; i += 4) {
            contours.curve(s[i], dy, s[i + 1], s[i + 2], s[i + 3], 0);
            dy = 0;
        }
    }

    private void alternatingCurves(boolean startHorizontal) {
        double[] s = stack;
        boolean horizontal = startHorizontal;
        for (int i = 0; i + 4 <= size; i += 4) {
            double last = size - i == 5 ? s[i + 4] : 0;
            if (horizontal) {
                contours.curve(s[i], 0, s[i + 1], s[i + 2], last, s[i + 3]);
            } else {
                contours.curve(0, s[i], s[i + 1], s[i + 2], s[i + 3], last);
            }
            horizontal = !horizontal;
        }
    }
}
