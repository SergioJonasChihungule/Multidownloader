package com.sergio.multidownload.music;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class AddedDatesTest {
    @Test
    public void soValeParaOFicheiroEditado() {
        String kept = AddedDates.encode(100, 5_000);
        assertEquals(100, AddedDates.decode(kept, 5_000, 900));
        assertEquals(900, AddedDates.decode(kept, 6_000, 900));
        assertEquals(900, AddedDates.decode("estragado", 5_000, 900));
    }
}
