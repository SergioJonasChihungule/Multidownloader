package com.sergio.multidownload.utils;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

import java.time.LocalDateTime;
import java.time.ZoneOffset;

public class VideoTextTest {
    private static final LocalDateTime NOW =
            LocalDateTime.of(2026, 12, 28, 15, 0);

    private static String age(LocalDateTime then) {
        return VideoText.age(then.toEpochSecond(ZoneOffset.UTC),
                NOW.toEpochSecond(ZoneOffset.UTC));
    }

    @Test public void views() {
        assertEquals("", VideoText.views(-1));
        assertEquals("0 visualizações", VideoText.views(0));
        assertEquals("1 visualização", VideoText.views(1));
        assertEquals("999 visualizações", VideoText.views(999));
        assertEquals("1 mil visualizações", VideoText.views(1_000));
        assertEquals("1,2 mil visualizações", VideoText.views(1_290));
        assertEquals("999 mil visualizações", VideoText.views(999_999));
        assertEquals("1,5 M de visualizações",
                VideoText.views(1_500_000));
        assertEquals("1,7 mil M de visualizações",
                VideoText.views(1_700_000_000L));
        assertEquals("12 mil a ver", VideoText.watching(12_345));
    }

    @Test public void age() {
        assertEquals("", VideoText.age(0, 1_000));
        assertEquals("há 5 minutos", age(NOW.minusMinutes(5)));
        assertEquals("há 1 hora", age(NOW.minusHours(1)));
        assertEquals("há 6 dias", age(NOW.minusDays(6)));
        assertEquals("há 2 semanas", age(NOW.minusWeeks(2)));
        assertEquals("há 1 mês", age(NOW.minusMonths(1)));
        assertEquals("há 11 meses", age(NOW.minusMonths(11)));
        assertEquals("há 1 ano", age(NOW.minusYears(1)));
    }

    /** O yt-dlp arredonda ao dia: a meia-noite seguinte nao pode
     *  transformar 3 anos em 2. */
    @Test public void ageToleratesRoundedDates() {
        assertEquals("há 3 anos", age(LocalDateTime.of(
                2023, 12, 29, 0, 0)));
    }

    @Test public void join() {
        assertEquals("Canal · há 1 dia",
                VideoText.join("Canal", "", "há 1 dia"));
    }

    @Test public void buttonLabel() {
        assertNull(VideoText.buttonLabel(null, 0));
        assertNull(VideoText.buttonLabel("Falhou: rede", 40));
        assertNull(VideoText.buttonLabel("Cancelado", 40));
        assertEquals("Guardado", VideoText.buttonLabel("Guardado", 100));
        assertEquals("A descarregar 42%",
                VideoText.buttonLabel("A descarregar", 42));
        assertEquals("Pausado 42%",
                VideoText.buttonLabel("Pausado", 42));
        assertEquals("A preparar",
                VideoText.buttonLabel("A preparar", 0));
    }
}
