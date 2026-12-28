package com.sergio.multidownload.utils;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.sergio.multidownload.models.DownloadJob;
import com.sergio.multidownload.ui.recents.RecentsStatusText;

import org.junit.Test;

import java.io.IOException;
import java.net.UnknownHostException;

public class WaitingNetworkTest {

    private static DownloadJob half() {
        DownloadJob job = new DownloadJob();
        job.paused = true;
        job.downloadedBytes = 45_200_000;
        job.totalBytes = 90_400_000;
        return job;
    }

    @Test
    public void waitingShowsWhyAndKeepsProgress() {
        DownloadJob job = half();
        job.waitingNetwork = true;
        String text = ProgressUtils.pausedText(job);
        assertTrue(ProgressUtils.isWaitingNetwork(text));
        // O registo so sobrevive a um reinicio se for «Pausado».
        assertTrue(text.startsWith("Pausado"));
        assertArrayEquals(new String[] {
                "Pausado · Aguardando pela ligação... 50%",
                FormatUtils.formatSize(45_200_000) + " / "
                        + FormatUtils.formatSize(90_400_000)},
                RecentsStatusText.splitDownloadLines(text, ""));
    }

    @Test
    public void waitingBeforeTheFirstByte() {
        DownloadJob job = new DownloadJob();
        job.waitingNetwork = true;
        assertEquals("Pausado · Aguardando pela ligação...",
                ProgressUtils.pausedText(job));
    }

    @Test
    public void pausedByHandIsNotWaiting() {
        assertFalse(ProgressUtils.isWaitingNetwork(
                ProgressUtils.pausedText(half())));
        assertFalse(ProgressUtils.isWaitingNetwork(null));
    }

    @Test
    public void serverRepliesAreNotLostConnections() {
        assertTrue(DownloadErrors.isServerReply(
                new IOException("HTTP 403 sem Range")));
        assertTrue(DownloadErrors.isServerReply(new Exception("x",
                new Exception("ERROR: HTTP Error 404: Not Found"))));
        assertFalse(DownloadErrors.isServerReply(
                new UnknownHostException("Unable to resolve host")));
        assertFalse(DownloadErrors.isServerReply(
                new IOException("HTTPSConnectionPool: timed out")));
        assertFalse(DownloadErrors.isServerReply(null));
    }
}
