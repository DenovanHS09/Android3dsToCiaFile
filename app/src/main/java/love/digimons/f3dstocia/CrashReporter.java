package love.digimons.f3dstocia;

import android.app.Application;
import android.os.Build;

import java.io.File;
import java.io.FileOutputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;

/**
 * Persists uncaught startup/runtime exceptions so they can be copied from
 * the next launch without requiring ADB or a computer.
 */
public class CrashReporter extends Application {
    private static final String REPORT_FILE = "last_crash_report.txt";

    @Override
    public void onCreate() {
        super.onCreate();
        final Thread.UncaughtExceptionHandler previous = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((thread, error) -> {
            saveReport(thread, error);
            if (previous != null) {
                previous.uncaughtException(thread, error);
            } else {
                android.os.Process.killProcess(android.os.Process.myPid());
                System.exit(10);
            }
        });
    }

    public static File getReportFile(Application application) {
        return new File(application.getFilesDir(), REPORT_FILE);
    }

    private void saveReport(Thread thread, Throwable error) {
        StringWriter trace = new StringWriter();
        error.printStackTrace(new PrintWriter(trace));
        String report = "Conversor 3DS - informe de error\n"
                + "Android: " + Build.VERSION.RELEASE + " (SDK " + Build.VERSION.SDK_INT + ")\n"
                + "Dispositivo: " + Build.MANUFACTURER + " " + Build.MODEL + "\n"
                + "Hilo: " + thread.getName() + "\n\n"
                + trace;
        try (FileOutputStream output = new FileOutputStream(getReportFile(this), false)) {
            output.write(report.getBytes(StandardCharsets.UTF_8));
            output.flush();
        } catch (Exception ignored) {
            // Never let diagnostics prevent the system's normal crash handling.
        }
    }
}
