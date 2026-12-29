package com.sergio.multidownload.recognize;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.UUID;

/** Pergunta ao Shazam que musica tem uma impressao digital. Nao e uma
 *  API publica: e a mesma que o SongRec usa, sem chave. Vai so a
 *  impressao digital, nunca a gravacao nem a localizacao. */
final class ShazamClient {
    private static final int TIMEOUT_MS = 8000;

    /** Demasiados pedidos seguidos a partir desta ligacao. */
    static final class BusyException extends IOException { }

    private ShazamClient() { }

    /** null se nao reconheceu. */
    static Song identify(short[] samples) throws IOException {
        HttpURLConnection connection = (HttpURLConnection) new URL(
                "https://amp.shazam.com/discovery/v5/en-US/GB/iphone/-/tag/"
                        + UUID.randomUUID().toString()
                                .toUpperCase(Locale.ROOT)
                        + "/" + UUID.randomUUID()
                        + "?sync=true&webv3=true&sampling=true&connected="
                        + "&shazamapiversion=v3&sharehub=true&video=v3")
                .openConnection();
        try {
            connection.setConnectTimeout(TIMEOUT_MS);
            connection.setReadTimeout(TIMEOUT_MS);
            connection.setRequestMethod("POST");
            connection.setDoOutput(true);
            connection.setRequestProperty("Content-Type",
                    "application/json");
            connection.setRequestProperty("Accept-Language", "en-US");
            connection.setRequestProperty("X-Shazam-Platform", "IPHONE");
            connection.setRequestProperty("X-Shazam-AppVersion", "14.1.0");
            byte[] body = request(samples).toString()
                    .getBytes(StandardCharsets.UTF_8);
            connection.setFixedLengthStreamingMode(body.length);
            try (OutputStream out = connection.getOutputStream()) {
                out.write(body);
            }
            int code = connection.getResponseCode();
            if (code == 429) throw new BusyException();
            // Sem corpo: nada reconhecido.
            if (code == 204) return null;
            if (code != 200) throw new IOException("HTTP " + code);
            return Song.from(new JSONObject(read(connection)));
        } catch (JSONException e) {
            throw new IOException(e);
        } finally {
            connection.disconnect();
        }
    }

    static JSONObject request(short[] samples) throws JSONException {
        return new JSONObject()
                .put("timezone", "Europe/London")
                .put("signature", new JSONObject()
                        .put("uri", Fingerprint.of(samples))
                        .put("samplems", samples.length * 1000L
                                / Fingerprint.RATE))
                .put("timestamp", System.currentTimeMillis())
                .put("context", new JSONObject())
                .put("geolocation", new JSONObject());
    }

    private static String read(HttpURLConnection connection)
            throws IOException {
        ByteArrayOutputStream text = new ByteArrayOutputStream();
        try (InputStream in = connection.getInputStream()) {
            byte[] chunk = new byte[8192];
            int count;
            while ((count = in.read(chunk)) > 0) {
                text.write(chunk, 0, count);
            }
        }
        return text.toString("UTF-8");
    }
}
