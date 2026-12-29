/*
 * Copyright 2026 OpenPDF
 *
 * Licensed under the LGPL 2.1 or MPL 2.0.
 */
package org.openpdf.text.pdf;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.io.IOException;
import java.io.InputStream;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * The expected boxes of the font Jaldi were calculated with the BoundsPen of fontTools.
 */
class CffGlyphBoundsTest {

    private static final int[] NO_SUBRS = {0};

    private static byte[] jaldi() throws IOException {
        try (InputStream in = CffGlyphBoundsTest.class.getResourceAsStream("/fonts/jaldi/Jaldi-Bold.otf")) {
            return in.readAllBytes();
        }
    }

    private static BaseFont font(byte[] data, String encoding, boolean embedded) throws IOException {
        return BaseFont.createFont("Jaldi-Bold.otf", encoding, embedded, false, data, null);
    }

    private static double[] bounds(String charstring) {
        byte[] data = HexFormat.of().parseHex(charstring);
        return new Type2CharstringBounds(data, NO_SUBRS).calculate(0, data.length, NO_SUBRS);
    }

    @ParameterizedTest
    @CsvSource({
            BaseFont.IDENTITY_H + ", true",
            BaseFont.WINANSI + ", true",
            BaseFont.WINANSI + ", false"
    })
    void boxOfCffGlyphIsRead(String encoding, boolean embedded) throws IOException {
        BaseFont font = font(jaldi(), encoding, embedded);

        assertThat(font.getCharBBox('A')).containsExactly(0, -1, 532, 610);
        assertThat(font.getCharBBox('g')).containsExactly(21, -184, 465, 461);
        assertThat(font.getCharBBox('(')).containsExactly(45, -180, 248, 680);
        assertThat(font.getCharBBox(' ')).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {BaseFont.IDENTITY_H, BaseFont.WINANSI})
    void ascentAndDescentOfCffFontAreKnown(String encoding) throws IOException {
        BaseFont font = font(jaldi(), encoding, true);

        assertThat(font.getAscentPoint("Ag", 10)).isCloseTo(6.1f, within(0.001f));
        assertThat(font.getDescentPoint("Ag", 10)).isCloseTo(-1.84f, within(0.001f));
    }

    @ParameterizedTest
    @ValueSource(strings = {BaseFont.IDENTITY_H, BaseFont.WINANSI})
    void fontWithMalformedCffTableIsLoadedWithoutBoxes(String encoding) throws IOException {
        byte[] data = jaldi();
        TrueTypeFont valid = (TrueTypeFont) font(data, encoding, true);
        Arrays.fill(data, valid.cffOffset, valid.cffOffset + valid.cffLength, (byte) 0);

        BaseFont font = font(data, encoding, true);

        assertThat(font.getCharBBox('A')).isNull();
        assertThat(font.getAscent("A")).isZero();
    }

    @Test
    void localSubroutinesOfTheFontDictAreUsedInCidKeyedFont() {
        String header = "01000401" + "000101010241";
        String topDict = "0001010115" + "1d0000002711" + "1d0000003e0c24" + "1d000000330c25";
        String emptyStringAndSubrIndex = "0000" + "0000";
        String charStrings = "000201010407" + "200a0e" + "200a0e";
        String fdSelect = "03" + "0002" + "000000" + "000101" + "0002";
        String fdArray = "00020101080f" + "8d1d0000005212" + "8d1d0000005f12";
        String horizontalLine = "8d13" + "0001010107" + "8b8b15ef060b";
        String verticalLine = "8d13" + "0001010107" + "8b8b15ef070b";

        int[][] bounds = CffGlyphBounds.read(HexFormat.of().parseHex(header + topDict + emptyStringAndSubrIndex
                + charStrings + fdSelect + fdArray + horizontalLine + verticalLine), 500);

        assertThat(bounds).isDeepEqualTo(new int[][]{{0, 0, 200, 0}, {0, 0, 0, 200}});
    }

    @Test
    @Timeout(value = 30, unit = TimeUnit.SECONDS, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
    void numberOfOperatorsIsLimited() {
        // subroutine n calls subroutine n + 1 a hundred times, and the last one returns
        byte[] data = new byte[9 * 200 + 1];
        int[] subrs = new int[11];
        for (int subr = 0; subr < 9; subr++) {
            subrs[subr + 1] = (subr + 1) * 200;
            for (int call = 0; call < 100; call++) {
                data[subr * 200 + call * 2] = (byte) (139 + subr + 1 - 107);
                data[subr * 200 + call * 2 + 1] = 29;
            }
        }
        data[1800] = 11;
        subrs[10] = data.length;

        assertThat(new Type2CharstringBounds(data, subrs).calculate(0, 200, NO_SUBRS)).isNull();
    }

    @Test
    void curveExtremaAreIncluded() {
        // 0 0 rmoveto 0 100 100 0 0 -100 rrcurveto endchar
        assertThat(bounds("8b8b15" + "8bef" + "ef8b" + "8b27" + "08" + "0e")).containsExactly(0, 0, 100, 75);
    }

    @Test
    void hintMaskBytesAreSkipped() {
        // 0 10 hstemhm, 0 10 hintmask with an implicit vstem, 5 hmoveto 10 hlineto endchar
        assertThat(bounds("8b9512" + "8b9513ff" + "9016" + "9506" + "0e")).containsExactly(5, 0, 15, 0);
    }

    @Test
    void dotsectionIsIgnored() {
        // 0 0 rmoveto 100 hlineto dotsection 100 vlineto endchar
        assertThat(bounds("8b8b15" + "ef06" + "0c00" + "ef07" + "0e")).containsExactly(0, 0, 100, 100);
    }

    @Test
    void flexOperatorsReturnToTheBaseline() {
        // 0 0 rmoveto, hflex 10 10 5 10 10 10 10
        assertThat(bounds("8b8b15" + "95959095959595" + "0c22" + "0e")).containsExactly(new double[]{0, 0, 60, 5},
                within(1e-9));
        // 0 0 rmoveto, hflex1 10 0 10 5 10 10 10 0 10
        assertThat(bounds("8b8b15" + "958b95909595958b95" + "0c24" + "0e")).containsExactly(
                new double[]{0, 0, 60, 5}, within(1e-9));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "0e", // no contours
            "9516", // only a move
            "8b8b15" + "0a", // call without a subroutine
            "8b8b15" + "95950502", // reserved operator
            "8b8b8b8b0e", // accented character
            "8b8b15" + "ef06" + "0c22" + "0e", // hflex without operands
            "8b8b15" + "ef8b0c0c" + "06" + "0e", // line with the length 100 / 0
            "1c00" // truncated number
    })
    void charstringWithoutReadableContoursHasNoBox(String charstring) {
        assertThat(bounds(charstring)).isNull();
    }

    @Test
    void recursiveSubroutineHasNoBox() {
        // subroutine 0 calls itself: -107 callgsubr
        byte[] data = HexFormat.of().parseHex("201d");

        assertThat(new Type2CharstringBounds(data, new int[]{0, 2}).calculate(0, 2, NO_SUBRS)).isNull();
    }
}
