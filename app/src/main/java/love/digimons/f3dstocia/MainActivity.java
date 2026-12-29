package love.digimons.f3dstocia;

import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.widget.Button;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.navigation.NavController;
import androidx.navigation.Navigation;
import androidx.navigation.ui.AppBarConfiguration;
import androidx.navigation.ui.NavigationUI;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.security.NoSuchAlgorithmException;
import java.util.Locale;
import java.util.zip.DataFormatException;

import love.digimons.f3dstocia.databinding.ActivityMainBinding;

public class MainActivity extends AppCompatActivity {
    private static final int REQUEST_CODE_PICK_FILE = 1;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        ActivityMainBinding binding = ActivityMainBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());

        AppBarConfiguration appBarConfiguration = new AppBarConfiguration.Builder(
                R.id.navigation_home, R.id.navigation_notifications).build();
        NavController navController = Navigation.findNavController(
                this, R.id.nav_host_fragment_activity_main);
        NavigationUI.setupActionBarWithNavController(this, navController, appBarConfiguration);
        NavigationUI.setupWithNavController(binding.navView, navController);

        Button buttonSelectFile = findViewById(R.id.buttonSelectFile);
        buttonSelectFile.setOnClickListener(v -> selectFile());
    }

    private void selectFile() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        startActivityForResult(intent, REQUEST_CODE_PICK_FILE);
    }

    private String getFileName(Uri fileUri) {
        String name = null;
        try (Cursor cursor = getContentResolver().query(
                fileUri, null, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                int nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (nameIndex >= 0) {
                    name = cursor.getString(nameIndex);
                }
            }
        }
        if (name == null || name.trim().isEmpty()) {
            name = fileUri.getLastPathSegment();
        }
        return name == null ? "converted-game" : name;
    }

    private String getOutputName(String inputName) throws IOException {
        int extensionIndex = inputName.lastIndexOf('.');
        if (extensionIndex <= 0) {
            throw new IOException("The selected file has no supported extension.");
        }

        String extension = inputName.substring(extensionIndex).toLowerCase(Locale.ROOT);
        if (!".3ds".equals(extension) && !".cci".equals(extension)) {
            throw new IOException("Unsupported file type. Select a .3ds or .cci file.");
        }
        String baseName = inputName.substring(0, extensionIndex)
                .replace("/", "_").replace("\\", "_").replace(":", "_");
        if (baseName.trim().isEmpty() || ".".equals(baseName) || "..".equals(baseName)) {
            throw new IOException("The selected file name is invalid.");
        }
        return baseName;
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, @Nullable Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQUEST_CODE_PICK_FILE || resultCode != RESULT_OK
                || data == null || data.getData() == null) {
            return;
        }

        Uri uri = data.getData();
        TextView textViewResult = findViewById(R.id.textViewResult);
        File tempFile = new File(getCacheDir(), "selected-input.3ds");
        File outputFile = null;

        try {
            String filename = getOutputName(getFileName(uri));
            copySelectedFile(uri, tempFile);

            File outputDirectory = getExternalFilesDir(null);
            if (outputDirectory == null) {
                outputDirectory = getFilesDir();
            }
            if (!outputDirectory.exists() && !outputDirectory.mkdirs()) {
                throw new IOException("Unable to create the output directory.");
            }

            outputFile = new File(outputDirectory, filename + ".cia");
            textViewResult.setText("");
            File3dsTocia.toCia(uri, outputFile, textViewResult, filename, tempFile, this);
            Toast.makeText(this, "Conversion completed.", Toast.LENGTH_LONG).show();
        } catch (Exception e) {
            closeConversionFiles();
            if (outputFile != null && outputFile.exists() && !outputFile.delete()) {
                textViewResult.setText("Conversion failed and the incomplete output could not be deleted: "
                        + e.getMessage());
            } else {
                textViewResult.setText("Conversion failed: " + e.getMessage());
            }
            Toast.makeText(this, "Conversion failed. Check the details.", Toast.LENGTH_LONG).show();
        } finally {
            closeConversionFiles();
            if (tempFile.exists()) {
                tempFile.delete();
            }
        }
    }

    private void closeConversionFiles() {
        try {
            if (File3dsTocia.rom != null) {
                File3dsTocia.rom.close();
                File3dsTocia.rom = null;
            }
        } catch (IOException ignored) {
            // The conversion result or original error is more useful to the user.
        }
        try {
            if (File3dsTocia.cia != null) {
                File3dsTocia.cia.close();
                File3dsTocia.cia = null;
            }
        } catch (IOException ignored) {
            // The conversion result or original error is more useful to the user.
        }
    }

    private void copySelectedFile(Uri uri, File destination) throws IOException {
        try (InputStream inputStream = getContentResolver().openInputStream(uri)) {
            if (inputStream == null) {
                throw new IOException("The selected file could not be opened.");
            }
            try (OutputStream outputStream = Files.newOutputStream(destination.toPath())) {
                byte[] buffer = new byte[64 * 1024];
                int count;
                while ((count = inputStream.read(buffer)) != -1) {
                    outputStream.write(buffer, 0, count);
                }
            }
        }
    }
}
