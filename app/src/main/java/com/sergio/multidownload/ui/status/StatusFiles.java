package com.sergio.multidownload.ui.status;

import android.os.Environment;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Pastas e tipos dos estados do WhatsApp. Extraido de
 *  StatusController sem mudar comportamento. */
public final class StatusFiles {

    private StatusFiles() { }

    /** Pastas .Statuses: WhatsApp, Business e caminho antigo. */
    public static List<File> dirs() {
        File root = Environment.getExternalStorageDirectory();
        List<File> dirs = new ArrayList<>();
        dirs.add(new File(root,
                "Android/media/com.whatsapp/WhatsApp/Media/.Statuses"));
        dirs.add(new File(root,
                "Android/media/com.whatsapp.w4b/WhatsApp Business"
                        + "/Media/.Statuses"));
        dirs.add(new File(root, "WhatsApp/Media/.Statuses"));
        dirs.add(new File(root, "WhatsApp Business/Media/.Statuses"));
        return dirs;
    }

    public static String keyOf(File file) {
        return file.getName() + ":" + file.length();
    }

    public static boolean isVideo(File file) {
        String name = file.getName().toLowerCase(Locale.ROOT);
        return name.endsWith(".mp4") || name.endsWith(".3gp")
                || name.endsWith(".mov") || name.endsWith(".mkv")
                || name.endsWith(".webm");
    }

    public static boolean isStatusMedia(File file) {
        String name = file.getName().toLowerCase(Locale.ROOT);
        return isVideo(file) || name.endsWith(".jpg")
                || name.endsWith(".jpeg") || name.endsWith(".png")
                || name.endsWith(".webp") || name.endsWith(".gif");
    }

    public static String mimeOf(File file) {
        String name = file.getName().toLowerCase(Locale.ROOT);
        if (name.endsWith(".mp4")) return "video/mp4";
        if (name.endsWith(".3gp")) return "video/3gpp";
        if (name.endsWith(".mov")) return "video/quicktime";
        if (name.endsWith(".mkv")) return "video/x-matroska";
        if (name.endsWith(".webm")) return "video/webm";
        if (name.endsWith(".png")) return "image/png";
        if (name.endsWith(".webp")) return "image/webp";
        if (name.endsWith(".gif")) return "image/gif";
        return "image/jpeg";
    }
}
