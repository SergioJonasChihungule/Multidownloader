package com.sergio.multidownload.data.models;

import android.net.Uri;
import android.widget.CheckBox;

public final class PickItem {
    public Uri uri;
    public String path;
    public String name;
    public long size;
    public long durationSec;
    public long dateMs;
    public boolean selected;
    public boolean image;
    public CheckBox check;
}
