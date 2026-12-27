package com.sergio.multidownload.data.models;

import org.json.JSONArray;

public final class VerifiedPin {
    public byte[] key;
    public JSONArray index;
    /** Indice ilegivel recriado vazio: orfaos preservados. */
    public boolean recovered;
}
