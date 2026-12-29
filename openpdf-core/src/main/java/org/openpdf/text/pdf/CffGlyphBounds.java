/*
 * Copyright 2026 OpenPDF
 *
 * Licensed under the LGPL 2.1 or MPL 2.0.
 */
package org.openpdf.text.pdf;

import java.util.HashMap;
import java.util.Map;

/**
 * Reads the bounding boxes of the glyphs of a CFF font. Unlike the <code>glyf</code> table of a TrueType font, a CFF
 * font does not store them, so they are calculated from the contours.
 */
final class CffGlyphBounds {

    private static final int MAX_DICT_LENGTH = 0xffff;
    private static final int MAX_FONT_DICTS = 256;
    private static final int CHAR_STRINGS = 17;
    private static final int PRIVATE = 18;
    private static final int SUBRS = 19;
    private static final int ESCAPE = 12;
    private static final int CHARSTRING_TYPE = ESCAPE << 8 | 6;
    private static final int FD_ARRAY = ESCAPE << 8 | 36;
    private static final int FD_SELECT = ESCAPE << 8 | 37;

    private final byte[] data;

    private CffGlyphBounds(byte[] data) {
        this.data = data;
    }

    /**
     * Reads the bounding boxes of all glyphs.
     *
     * @param cff        the CFF font
     * @param unitsPerEm the number of glyph units in the em square
     * @return the boxes by glyph index as [llx, lly, urx, ury] in normalized 1000 units, with <code>null</code> for a
     * glyph without contours or with contours that cannot be read
     * @throws RuntimeException if the font is malformed
     */
    static int[][] read(byte[] cff, int unitsPerEm) {
        return new CffGlyphBounds(cff).readGlyphs(unitsPerEm);
    }

    private int[][] readGlyphs(int unitsPerEm) {
        int topDictIndex = indexEnd(card8(2));
        int stringIndex = indexEnd(topDictIndex);
        int[] topDicts = readIndex(topDictIndex);
        Map<Integer, int[]> topDict = readDict(topDicts[0], topDicts[1]);
        int[] offsets = readIndex(topDict.get(CHAR_STRINGS)[0]);
        int[][] bounds = new int[offsets.length - 1][];
        if (topDict.getOrDefault(CHARSTRING_TYPE, new int[]{2})[0] != 2) {
            return bounds;
        }
        boolean cidKeyed = topDict.containsKey(FD_ARRAY);
        int[][] localSubrs = cidKeyed ? readFontDictSubrs(topDict.get(FD_ARRAY)[0])
                : new int[][]{readLocalSubrs(topDict)};
        int[] fontDicts = cidKeyed ? readFontDictIndexes(topDict.get(FD_SELECT)[0], bounds.length)
                : new int[bounds.length];
        Type2CharstringBounds charstrings = new Type2CharstringBounds(data, readIndex(indexEnd(stringIndex)));
        for (int glyph = 0; glyph < bounds.length; glyph++) {
            double[] box = charstrings.calculate(offsets[glyph], offsets[glyph + 1], localSubrs[fontDicts[glyph]]);
            bounds[glyph] = normalize(box, unitsPerEm);
        }
        return bounds;
    }

    private static int[] normalize(double[] box, int unitsPerEm) {
        if (box == null) {
            return null;
        }
        int[] normalized = new int[box.length];
        for (int i = 0; i < box.length; i++) {
            normalized[i] = (int) Math.round(box[i] * 1000 / unitsPerEm);
        }
        return normalized;
    }

    private int[][] readFontDictSubrs(int fontDictIndex) {
        int[] dicts = readIndex(fontDictIndex);
        if (dicts.length - 1 > MAX_FONT_DICTS) {
            throw new IllegalArgumentException("Too many font dicts");
        }
        int[][] subrs = new int[dicts.length - 1][];
        for (int i = 0; i < subrs.length; i++) {
            subrs[i] = readLocalSubrs(readDict(dicts[i], dicts[i + 1]));
        }
        return subrs;
    }

    private int[] readLocalSubrs(Map<Integer, int[]> fontDict) {
        int[] privateRange = fontDict.get(PRIVATE);
        if (privateRange != null) {
            int start = privateRange[1];
            int[] subrs = readDict(start, start + privateRange[0]).get(SUBRS);
            if (subrs != null) {
                return readIndex(start + subrs[0]);
            }
        }
        return new int[1];
    }

    private int[] readFontDictIndexes(int offset, int glyphs) {
        int[] indexes = new int[glyphs];
        int format = card8(offset);
        if (format == 0) {
            for (int glyph = 0; glyph < glyphs; glyph++) {
                indexes[glyph] = card8(offset + 1 + glyph);
            }
        } else if (format == 3) {
            int range = offset + 3;
            for (int glyph = 0; glyph < glyphs; glyph++) {
                while (glyph >= card16(range + 3)) {
                    range += 3;
                }
                indexes[glyph] = card8(range + 2);
            }
        } else {
            throw new IllegalArgumentException("Unknown FDSelect format " + format);
        }
        return indexes;
    }

    /**
     * Reads the integer operands of a DICT by operator. A real number is read as 0, as no operator that is needed here
     * has one.
     */
    private Map<Integer, int[]> readDict(int start, int end) {
        if (end - start > MAX_DICT_LENGTH) {
            throw new IllegalArgumentException("A DICT is too long");
        }
        Map<Integer, int[]> dict = new HashMap<>();
        int[] operands = new int[48];
        int count = 0;
        int pos = start;
        while (pos < end) {
            int first = card8(pos++);
            if (first <= 21) {
                int operator = first == ESCAPE ? ESCAPE << 8 | card8(pos++) : first;
                dict.put(operator, operands.clone());
                count = 0;
            } else if (first == 30) {
                operands[count++] = 0;
                while ((card8(pos++) & 0xf) != 0xf) {
                    // skip the digits
                }
            } else {
                int length = operandLength(first);
                operands[count++] = operand(first, pos);
                pos += length;
            }
        }
        return dict;
    }

    private static int operandLength(int first) {
        return switch (first) {
            case 28 -> 2;
            case 29 -> 4;
            default -> first <= 246 ? 0 : 1;
        };
    }

    private int operand(int first, int pos) {
        if (first == 28) {
            return (short) card16(pos);
        }
        if (first == 29) {
            return card16(pos) << 16 | card16(pos + 2);
        }
        if (first <= 246) {
            return first - 139;
        }
        return first <= 250 ? (first - 247) * 256 + card8(pos) + 108 : -(first - 251) * 256 - card8(pos) - 108;
    }

    /**
     * Reads the offsets of the objects of an INDEX, followed by the end of the last object.
     */
    private int[] readIndex(int start) {
        int count = card16(start);
        int[] offsets = new int[count + 1];
        if (count == 0) {
            return offsets;
        }
        int offSize = card8(start + 2);
        int base = start + 2 + (count + 1) * offSize;
        for (int i = 0; i <= count; i++) {
            int offset = 0;
            for (int k = 0; k < offSize; k++) {
                offset = offset << 8 | card8(start + 3 + i * offSize + k);
            }
            offsets[i] = base + offset;
            if (offset < 1 || offsets[i] > data.length || i > 0 && offsets[i] < offsets[i - 1]) {
                throw new IllegalArgumentException("Invalid offset in an INDEX");
            }
        }
        return offsets;
    }

    private int indexEnd(int start) {
        int[] offsets = readIndex(start);
        return offsets.length == 1 ? start + 2 : offsets[offsets.length - 1];
    }

    private int card8(int offset) {
        return data[offset] & 0xff;
    }

    private int card16(int offset) {
        return card8(offset) << 8 | card8(offset + 1);
    }
}
