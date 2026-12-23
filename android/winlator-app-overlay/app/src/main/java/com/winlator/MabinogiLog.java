package com.winlator;

import android.content.Context;

import java.io.File;
import java.io.FileOutputStream;
import java.io.FileWriter;
import java.io.RandomAccessFile;

/** Small session log shared between MabinogiActivity and the Wine launch in XServerDisplayActivity. */
public final class MabinogiLog {
    private static final Object LOCK = new Object();

    private MabinogiLog() {}

    public static File file(Context context) {
        return new File(context.getFilesDir(), "mabinogi.log");
    }

    public static void truncate(Context context) {
        synchronized (LOCK) {
            try (FileOutputStream out = new FileOutputStream(file(context), false)) {}
            catch (Exception ignored) {}
        }
    }

    public static void append(Context context, String line) {
        synchronized (LOCK) {
            try (FileWriter writer = new FileWriter(file(context), true)) {
                writer.write(line);
                writer.write('\n');
            }
            catch (Exception ignored) {}
        }
    }

    public static String tail(Context context, int maxChars) {
        synchronized (LOCK) {
            File f = file(context);
            if (!f.isFile()) return "";
            try (RandomAccessFile raf = new RandomAccessFile(f, "r")) {
                long len = raf.length();
                long start = Math.max(0, len - maxChars);
                raf.seek(start);
                byte[] buf = new byte[(int)(len - start)];
                raf.readFully(buf);
                String s = new String(buf, "UTF-8");
                if (start > 0) {
                    int nl = s.indexOf('\n');
                    if (nl >= 0) s = s.substring(nl + 1);
                }
                return s;
            }
            catch (Exception e) {
                return "";
            }
        }
    }
}
