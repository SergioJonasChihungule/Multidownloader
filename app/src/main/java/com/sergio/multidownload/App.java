package com.sergio.multidownload;

import android.app.Application;
import android.content.res.Configuration;

import com.sergio.multidownload.utils.Lang;

/** Mantem o idioma dos textos que nao vem dos recursos. */
public final class App extends Application {
    @Override
    public void onCreate() {
        super.onCreate();
        Lang.update(this);
    }

    @Override
    public void onConfigurationChanged(Configuration config) {
        super.onConfigurationChanged(config);
        Lang.update(this);
    }
}
