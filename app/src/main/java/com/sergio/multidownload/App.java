package com.sergio.multidownload;

import android.app.Application;
import android.content.res.Configuration;

import com.sergio.multidownload.crash.CrashLog;
import com.sergio.multidownload.utils.Lang;

/** Mantem o idioma dos textos que nao vem dos recursos e guarda os
 *  erros que fecham a app. */
public final class App extends Application {
    @Override
    public void onCreate() {
        super.onCreate();
        Lang.update(this);
        CrashLog.install(this);
    }

    @Override
    public void onConfigurationChanged(Configuration config) {
        super.onConfigurationChanged(config);
        Lang.update(this);
    }
}
