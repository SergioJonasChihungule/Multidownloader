package com.sergio.multidownload.download.engine;

import org.junit.Test;

public class NetworkWatcherTest {
    /** O servico cria-o num campo, antes de o Android lhe dar o
     *  contexto: usa-lo no construtor fechava a app ao baixar. */
    @Test
    public void constructorDoesNotTouchTheService() {
        new NetworkWatcher(null);
    }
}
