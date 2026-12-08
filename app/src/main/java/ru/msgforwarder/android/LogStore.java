package ru.msgforwarder.android;

import android.content.Context;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.Date;
import java.util.Deque;
import java.util.Locale;

/** Приватный лог диагностики: ротация 1 МБ + один бэкап. */
final class LogStore {
    private static final String CURRENT = "diagnostic.log";
    private static final String BACKUP = "diagnostic.log.1";
    private static final long MAX_BYTES = 1024L * 1024L;

    private final Context context;
    // Общий lock на процесс: экземпляров LogStore несколько (сервис, слушатель, UI),
    // и ротация файла должна быть согласованной.
    private static final Object lock = new Object();

    LogStore(Context context) {
        this.context = context.getApplicationContext();
    }

    File currentFile() {
        return new File(context.getFilesDir(), CURRENT);
    }

    /** Класс и сообщение исключения одной строкой, без переводов строк. */
    static String describe(Throwable t) {
        if (t == null) {
            return "null";
        }
        String message = t.getMessage();
        if (message == null) {
            message = "";
        }
        message = message.replace('\r', ' ').replace('\n', ' ').replace('\t', ' ');
        if (message.length() > 300) {
            message = message.substring(0, 300);
        }
        return t.getClass().getSimpleName() + ": " + message;
    }

    void append(String line) {
        synchronized (lock) {
            File file = currentFile();
            if (file.exists() && file.length() >= MAX_BYTES) {
                File backup = new File(context.getFilesDir(), BACKUP);
                backup.delete();
                if (!file.renameTo(backup) && file.exists()) {
                    // Если переименование не удалось — обнуляем файл, чтобы не расти бесконечно.
                    try {
                        new FileOutputStream(file, false).close();
                    } catch (IOException ignored) {
                        // Лог не должен ронять приложение.
                    }
                }
            }
            String stamped = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
                    .format(new Date()) + " " + line;
            try (FileOutputStream out = new FileOutputStream(file, true)) {
                out.write((stamped + "\n").getBytes(StandardCharsets.UTF_8));
            } catch (IOException ignored) {
                // Диагностический лог не должен ронять приложение.
            }
        }
    }

    void clear() {
        synchronized (lock) {
            currentFile().delete();
            new File(context.getFilesDir(), BACKUP).delete();
        }
    }

    String tail(int maxLines) {
        synchronized (lock) {
            File file = currentFile();
            if (!file.exists()) {
                return "";
            }
            Deque<String> lines = new ArrayDeque<>();
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(new FileInputStream(file), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    lines.addLast(line);
                    while (lines.size() > maxLines) {
                        lines.removeFirst();
                    }
                }
            } catch (IOException ignored) {
                return "";
            }
            StringBuilder out = new StringBuilder();
            for (String line : lines) {
                out.append(line).append('\n');
            }
            return out.toString();
        }
    }
}
