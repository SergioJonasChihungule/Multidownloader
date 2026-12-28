package com.sergio.multidownload.download.subtitle;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class SubtitleTextTest {
    private static String srt(String text) {
        return SubtitleText.toSrt(SubtitleText.parse(text));
    }

    @Test public void cleansVtt() {
        assertEquals("1\n00:00:01,500 --> 00:00:02,000\nOlá & «tu»\n"
                        + "Dois\n\n",
                srt("WEBVTT\n\nNOTE nada\n\nid\n00:01.500 --> 00:02.000"
                        + " align:start\n<i>Olá</i> &amp; «tu»\n"
                        + "{\\an8}Dois\n\nNOTE fim\n"));
    }

    @Test public void unrollsAutomaticCaptions() {
        String rolling = "WEBVTT\n\n"
                + "00:00:00.000 --> 00:00:02.000\n \nolá<c> a</c>\n\n"
                + "00:00:02.000 --> 00:00:02.010\nolá a\n \n\n"
                + "00:00:02.010 --> 00:00:04.000\nolá a\ntodos\n\n"
                + "00:00:04.000 --> 00:00:04.010\ntodos\n \n\n";
        assertEquals("1\n00:00:00,000 --> 00:00:02,010\nolá a\n\n"
                + "2\n00:00:02,010 --> 00:00:04,010\ntodos\n\n",
                srt(rolling));
    }

    @Test public void readsAnEmptyFirstLine() {
        assertEquals("1\n00:00:01,000 --> 00:00:03,000\nolá\n\n",
                srt("1\n00:00:01,000 --> 00:00:03,000\n\r\nolá\n\n"
                + "2\n00:00:04,000 --> 00:00:05,000\n\n"
                + "3\n00:00:06,000 --> 00:00:07,000\n\n"));
    }

    @Test public void keepsRealRepetitions() {
        assertEquals("1\n00:00:01,000 --> 00:00:02,000\nNão!\n\n"
                + "2\n00:00:02,000 --> 00:00:03,000\nNão!\n\n"
                + "3\n00:00:05,000 --> 00:00:06,000\n12\n\n"
                + "4\n00:00:07,000 --> 00:00:08,000\nFim\n\n",
                srt("1\n00:00:01,000 --> 00:00:02,000\nNão!\n\n"
                + "2\n00:00:02,000 --> 00:00:03,000\nNão!\n\n"
                + "3\n00:00:05,000 --> 00:00:06,000\n12\n\n"
                + "4\n00:00:07,000 --> 00:00:08,000\nFim\n"));
    }

    @Test public void neverShowsTwoAtOnce() {
        assertEquals("1\n00:00:01,000 --> 00:00:02,000\nA\nB\n\n"
                + "2\n00:00:02,000 --> 00:00:04,000\nC\n\n",
                srt("00:01.000 --> 00:03.000\nA\n\n"
                + "00:01.000 --> 00:02.500\nB\n\n"
                + "00:02.000 --> 00:04.000\nC\n"));
    }

    @Test public void cutsAClip() {
        assertEquals("1\n00:00:00,000 --> 00:00:01,000\nA\n\n"
                + "2\n00:00:03,000 --> 00:00:05,000\nB\n\n",
                SubtitleText.toSrt(SubtitleText.cut(SubtitleText.parse(
                        "00:08.000 --> 00:11.000\nA\n\n"
                        + "00:13.000 --> 00:17.000\nB\n\n"
                        + "00:20.000 --> 00:21.000\nC\n"),
                        10_000, 15_000)));
    }
}
