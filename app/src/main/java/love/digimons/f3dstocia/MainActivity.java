package love.digimons.f3dstocia;

import love.digimons.f3dstocia.ui.working.WorkingFragment;

import android.app.ProgressDialog;
import androidx.appcompat.app.AlertDialog;
import android.content.Intent;
import android.content.ClipboardManager;
import android.content.ClipData;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.OpenableColumns;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.navigation.NavController;
import androidx.navigation.ui.AppBarConfiguration;
import androidx.navigation.ui.NavigationUI;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import com.google.android.material.appbar.MaterialToolbar;
import love.digimons.f3dstocia.databinding.ActivityMainBinding;

public class MainActivity extends AppCompatActivity implements WorkingFragment.OnWorkingFragmentListener {
    private static final int REQUEST_CODE_PICK_FILE = 1;
    private final ExecutorService conversionExecutor = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private Future<?> currentTask;
    private ProgressDialog progressDialog;
    private volatile boolean conversionCancelled;
    private TextView resultView;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        // Check for a saved crash before inflating the normal UI. If layout or
        // navigation initialization caused the previous crash, this safe path
        // still allows the user to retrieve its stack trace.
        File previousCrash = CrashReporter.getReportFile((CrashReporter) getApplication());
        if (previousCrash.isFile()) {
            showPreviousCrashReport(previousCrash);
            return;
        }

        ActivityMainBinding binding = ActivityMainBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        MaterialToolbar toolbar = binding.toolbar;
        setSupportActionBar(toolbar);
        AppBarConfiguration appBarConfiguration = new AppBarConfiguration.Builder(
                R.id.navigation_home, R.id.navigation_notifications).build();
        // Resolve the controller from the NavHostFragment directly.
        // This avoids relying on a view-level NavController tag during startup.
        androidx.navigation.fragment.NavHostFragment navHost =
                (androidx.navigation.fragment.NavHostFragment) getSupportFragmentManager()
                        .findFragmentById(R.id.nav_host_fragment_activity_main);
        if (navHost == null) {
            navHost = androidx.navigation.fragment.NavHostFragment.create(
                    R.navigation.mobile_navigation);
            getSupportFragmentManager().beginTransaction()
                    .replace(R.id.nav_host_fragment_activity_main, navHost)
                    .setPrimaryNavigationFragment(navHost)
                    .commitNow();
        }
        NavController navController = navHost.getNavController();
        NavigationUI.setupActionBarWithNavController(this, navController, appBarConfiguration);
        NavigationUI.setupWithNavController(binding.navView, navController);

    }


    private void showPreviousCrashReport(File reportFile) {
        String report;
        try {
            report = new String(Files.readAllBytes(reportFile.toPath()), StandardCharsets.UTF_8);
        } catch (IOException error) {
            report = "No se pudo leer el informe: " + error.getMessage();
        }
        if (report.length() > 12000) {
            report = report.substring(0, 12000) + "\n\n[Informe truncado para mostrarlo en pantalla]";
        }
        final String reportToCopy = report;
        new AlertDialog.Builder(this)
                .setTitle("Se detectó un cierre inesperado")
                .setMessage("La ejecución anterior terminó con un error. Copia este informe y envíamelo para localizar la causa.\n\n" + reportToCopy)
                .setPositiveButton("Copiar informe", (dialog, which) -> {
                    ClipboardManager clipboard = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                    if (clipboard != null) {
                        clipboard.setPrimaryClip(ClipData.newPlainText("Informe de error Conversor 3DS", reportToCopy));
                        Toast.makeText(this, "Informe copiado. Pégalo en el chat.", Toast.LENGTH_LONG).show();
                        reportFile.delete();
                    } else {
                        Toast.makeText(this, "No se pudo acceder al portapapeles.", Toast.LENGTH_LONG).show();
                    }
                    finish();
                })
                .setNegativeButton("Cerrar", (dialog, which) -> finish())
                .setCancelable(false)
                .show();
    }

    @Override
    public void onSelectFileRequested(TextView view) {
        resultView = view;
        selectFile();
    }

    @Override
    public void onWorkingViewDestroyed(TextView view) {
        if (resultView == view) resultView = null;
    }

    private void selectFile() {
        if (currentTask != null && !currentTask.isDone()) {
            Toast.makeText(this, "Ya hay una conversión en curso.", Toast.LENGTH_SHORT).show();
            return;
        }
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        startActivityForResult(intent, REQUEST_CODE_PICK_FILE);
    }

    private String getFileName(Uri fileUri) {
        String name = null;
        try (Cursor cursor = getContentResolver().query(fileUri, null, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                int nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (nameIndex >= 0) name = cursor.getString(nameIndex);
            }
        }
        if (name == null || name.trim().isEmpty()) name = fileUri.getLastPathSegment();
        return name == null ? "converted-game" : name;
    }

    private String getBaseName(String inputName) throws IOException {
        int extensionIndex = inputName.lastIndexOf('.');
        if (extensionIndex <= 0) throw new IOException("El archivo no tiene una extensión compatible.");
        String extension = inputName.substring(extensionIndex).toLowerCase(Locale.ROOT);
        if (!".3ds".equals(extension) && !".cci".equals(extension) && !".cia".equals(extension)) {
            throw new IOException("Formato no admitido. Selecciona un archivo .3ds, .cci o .cia.");
        }
        String baseName = inputName.substring(0, extensionIndex)
                .replace("/", "_").replace("\\", "_").replace(":", "_");
        if (baseName.trim().isEmpty() || ".".equals(baseName) || "..".equals(baseName)) {
            throw new IOException("El nombre del archivo no es válido.");
        }
        return baseName;
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, @Nullable Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQUEST_CODE_PICK_FILE || resultCode != RESULT_OK
                || data == null || data.getData() == null) return;

        final Uri uri = data.getData();
        final String inputName = getFileName(uri);
        String extension = inputName.toLowerCase(Locale.ROOT);
        if (extension.endsWith(".cia")) {
            new AlertDialog.Builder(this)
                    .setTitle("Formato de salida")
                    .setItems(new String[]{"Nintendo 3DS (.3ds) — Azahar", "CCI (.cci) — Azahar"},
                            (dialog, which) -> startConversion(uri, inputName,
                                    which == 0 ? ".3ds" : ".cci"))
                    .setNegativeButton("Cancelar", null)
                    .show();
        } else {
            startConversion(uri, inputName, ".3ds");
        }
    }

    private void startConversion(final Uri uri, final String inputName,
                                 final String ciaOutputExtension) {
        final TextView resultView = this.resultView;
        if (resultView == null) {
            Toast.makeText(this, "La pantalla de conversión no está disponible.", Toast.LENGTH_LONG).show();
            return;
        }
        final File tempFile = new File(getCacheDir(), "selected-input.bin");

        conversionCancelled = false;
        resultView.setText("Preparando conversión...");
        progressDialog = new ProgressDialog(this);
        progressDialog.setTitle("Conversión");
        progressDialog.setMessage("Procesando archivo...");
        progressDialog.setProgressStyle(ProgressDialog.STYLE_HORIZONTAL);
        progressDialog.setIndeterminate(true);
        progressDialog.setCancelable(true);
        progressDialog.setOnCancelListener(dialog -> {
            conversionCancelled = true;
            if (currentTask != null) currentTask.cancel(true);
        });
        progressDialog.show();

        currentTask = conversionExecutor.submit(() -> {
            File outputFile = null;
            try {
                String baseName = getBaseName(inputName);
                copySelectedFile(uri, tempFile);
                checkCancelled();

                File outputDirectory = getExternalFilesDir(null);
                if (outputDirectory == null) outputDirectory = getFilesDir();
                if (!outputDirectory.exists() && !outputDirectory.mkdirs()) {
                    throw new IOException("No se pudo crear la carpeta de salida.");
                }

                if (CiaToCci.isCia(tempFile)) {
                    File candidate = new File(outputDirectory, baseName + ciaOutputExtension);
                    if (candidate.exists()) throw new IOException("Ya existe un archivo con ese nombre: " + candidate.getName());
                    outputFile = candidate;
                    CiaToCci.convert(tempFile, outputFile, (completed, total) ->
                            mainHandler.post(() -> {
                                if (progressDialog != null && progressDialog.isShowing()) {
                                    progressDialog.setIndeterminate(false);
                                    progressDialog.setMax(100);
                                    progressDialog.setProgress((int) (completed * 100 / Math.max(1, total)));
                                    progressDialog.setMessage("Reconstruyendo imagen NCSD...");
                                }
                            }));
                    final File result = outputFile;
                    final String selectedExtension = ciaOutputExtension;
                    mainHandler.post(() -> {
                        resultView.setText("Conversión CIA → " + selectedExtension + " completada.\n\n"
                                + "Aviso: la cabecera NCSD reconstruida no está firmada por Nintendo. "
                                + "Está orientada a emuladores como Azahar y entornos compatibles; "
                                + "no se garantiza su funcionamiento como cartucho original.\n\nRuta: "
                                + result.getPath());
                        Toast.makeText(this, "Conversión completada.", Toast.LENGTH_LONG).show();
                    });
                } else if (isCci(tempFile)) {
                    File candidate = new File(outputDirectory, baseName + ".cia");
                    if (candidate.exists()) throw new IOException("Ya existe un archivo con ese nombre: " + candidate.getName());
                    outputFile = candidate;
                    File3dsTocia.toCia(uri, outputFile, resultView, baseName, tempFile, this);
                    final File result = outputFile;
                    mainHandler.post(() -> {
                        resultView.append("\n\nRuta: " + result.getPath());
                        Toast.makeText(this, "Conversión completada.", Toast.LENGTH_LONG).show();
                    });
                } else {
                    throw new IOException("El contenido no tiene una cabecera CIA o NCSD reconocible.");
                }
            } catch (Exception error) {
                if (outputFile != null && outputFile.exists()) outputFile.delete();
                final String message = conversionCancelled || Thread.currentThread().isInterrupted()
                        ? "Conversión cancelada." : "Conversión fallida: " + error.getMessage();
                mainHandler.post(() -> {
                    resultView.setText(message);
                    Toast.makeText(this, message, Toast.LENGTH_LONG).show();
                });
            } finally {
                closeConversionFiles();
                if (tempFile.exists()) tempFile.delete();
                mainHandler.post(() -> {
                    if (progressDialog != null && progressDialog.isShowing()) progressDialog.dismiss();
                    progressDialog = null;
                });
            }
        });
    }

    private boolean isCci(File file) throws IOException {
        if (file.length() < 0x104) return false;
        try (java.io.RandomAccessFile input = new java.io.RandomAccessFile(file, "r")) {
            input.seek(0x100);
            return input.readByte() == 'N' && input.readByte() == 'C'
                    && input.readByte() == 'S' && input.readByte() == 'D';
        }
    }

    private void checkCancelled() throws IOException {
        if (conversionCancelled || Thread.currentThread().isInterrupted()) {
            throw new IOException("Conversión cancelada.");
        }
    }

    private void closeConversionFiles() {
        try {
            if (File3dsTocia.rom != null) {
                File3dsTocia.rom.close();
                File3dsTocia.rom = null;
            }
        } catch (IOException ignored) { }
        try {
            if (File3dsTocia.cia != null) {
                File3dsTocia.cia.close();
                File3dsTocia.cia = null;
            }
        } catch (IOException ignored) { }
    }

    private void copySelectedFile(Uri uri, File destination) throws IOException {
        try (InputStream inputStream = getContentResolver().openInputStream(uri)) {
            if (inputStream == null) throw new IOException("No se pudo abrir el archivo seleccionado.");
            try (OutputStream outputStream = Files.newOutputStream(destination.toPath())) {
                byte[] buffer = new byte[64 * 1024];
                int count;
                while ((count = inputStream.read(buffer)) != -1) {
                    checkCancelled();
                    outputStream.write(buffer, 0, count);
                }
            }
        }
    }

    @Override
    protected void onDestroy() {
        if (currentTask != null) currentTask.cancel(true);
        conversionExecutor.shutdownNow();
        if (progressDialog != null && progressDialog.isShowing()) progressDialog.dismiss();
        super.onDestroy();
    }
}
