package io.github.kurofunways.lyrics;

import android.app.Activity;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.DocumentsContract;
import android.view.WindowInsets;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class MainActivity extends Activity {
    private static final int PICK_FOLDER = 10;
    private static final int INSTALL_PERMISSION = 11;
    private final ExecutorService updateWorker = Executors.newSingleThreadExecutor();
    private Button updateButton;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private Uri folder;
    private Button choose, refresh;
    private TextView location, status;
    private ArrayAdapter<String> adapter;
    private boolean scanning;

    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }
    private TextView label(String value, int size, int color) {
        TextView view = new TextView(this);
        view.setText(value); view.setTextSize(size); view.setTextColor(color);
        return view;
    }
    private void addLabel(LinearLayout layout, TextView view, int top, int bottom) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
        p.topMargin = dp(top); p.bottomMargin = dp(bottom); layout.addView(view, p);
    }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.rgb(17, 24, 39));
        root.setPadding(dp(20), dp(20), dp(20), dp(20));
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            if (Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                v.setPadding(dp(20)+bars.left, dp(20)+bars.top, dp(20)+bars.right, dp(20)+bars.bottom);
            } else {
                v.setPadding(dp(20)+insets.getSystemWindowInsetLeft(), dp(20)+insets.getSystemWindowInsetTop(), dp(20)+insets.getSystemWindowInsetRight(), dp(20)+insets.getSystemWindowInsetBottom());
            }
            return WindowInsets.CONSUMED;
        });
        setContentView(root);
        root.requestApplyInsets();
        TextView title = label("KURO LYRICS", 27, Color.WHITE);
        title.setTypeface(null, Typeface.BOLD); addLabel(root, title, 0, 3);
        addLabel(root, label("Biblioteca de animações · 0.2", 15, 0xffcbd5e1), 0, 20);
        choose = new Button(this); choose.setText("Escolher pasta");
        root.addView(choose, new LinearLayout.LayoutParams(-1, -2));
        choose.setOnClickListener(v -> pickFolder());
        location = label("Nenhuma pasta selecionada", 14, 0xffcbd5e1); addLabel(root, location, 10, 4);
        refresh = new Button(this); refresh.setText("Atualizar lista"); refresh.setEnabled(false);
        root.addView(refresh, new LinearLayout.LayoutParams(-1, -2));
        refresh.setOnClickListener(v -> scan());
        status = label("Escolha a pasta que contém os ZIPs de animações.", 15, 0xffa9c7ff);
        addLabel(root, status, 16, 8);
        ListView list = new ListView(this);
        adapter = new ArrayAdapter<>(this, android.R.layout.simple_list_item_1, new ArrayList<String>());
        list.setAdapter(adapter); root.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));
        updateButton = new Button(this); updateButton.setText("Atualizar aplicativo");
        root.addView(updateButton, new LinearLayout.LayoutParams(-1, -2));
        updateButton.setOnClickListener(v -> checkUpdate());
        addLabel(root, label("Somente leitura · Sem extração ou IA", 12, 0xff94a3b8), 10, 0);
        String saved = getPreferences(MODE_PRIVATE).getString("folder", null);
        if (saved != null) { folder = Uri.parse(saved); scan(); }
    }

    private void pickFolder() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION | Intent.FLAG_GRANT_PREFIX_URI_PERMISSION);
        try { startActivityForResult(intent, PICK_FOLDER); }
        catch (RuntimeException ex) { status.setText("Seletor de pastas indisponível neste aparelho."); }
    }
    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == INSTALL_PERMISSION) {
            if (Build.VERSION.SDK_INT >= 26 && getPackageManager().canRequestPackageInstalls()) openInstaller();
            else android.widget.Toast.makeText(this, "Instalação não autorizada.", android.widget.Toast.LENGTH_LONG).show();
            return;
        }
        if (requestCode != PICK_FOLDER || resultCode != RESULT_OK || data == null || data.getData() == null) return;
        Uri selected = data.getData();
        boolean persisted = false;
        try {
            getContentResolver().takePersistableUriPermission(selected, Intent.FLAG_GRANT_READ_URI_PERMISSION);
            persisted = true;
        } catch (SecurityException ex) { /* Session access may still be available. */ }
        if (folder != null && !folder.equals(selected)) {
            try { getContentResolver().releasePersistableUriPermission(folder, Intent.FLAG_GRANT_READ_URI_PERMISSION); }
            catch (SecurityException ex) { /* Not previously persisted. */ }
        }
        folder = selected;
        if (persisted) getPreferences(MODE_PRIVATE).edit().putString("folder", folder.toString()).apply();
        else getPreferences(MODE_PRIVATE).edit().remove("folder").apply();
        scan();
    }
    private List<ZipScanner.Entry> children(Uri tree, String id) throws Exception {
        Uri query = DocumentsContract.buildChildDocumentsUriUsingTree(tree, id);
        String[] columns = {DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_MIME_TYPE};
        List<ZipScanner.Entry> rows = new ArrayList<>();
        try (Cursor cursor = getContentResolver().query(query, columns, null, null, null)) {
            if (cursor == null) throw new IllegalStateException("Pasta inacessível.");
            while (cursor.moveToNext()) {
                if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
                rows.add(new ZipScanner.Entry(cursor.getString(0), cursor.getString(1), DocumentsContract.Document.MIME_TYPE_DIR.equals(cursor.getString(2))));
            }
        }
        return rows;
    }
    private String displayName(Uri tree, String id) {
        Uri document = DocumentsContract.buildDocumentUriUsingTree(tree, id);
        try (Cursor cursor = getContentResolver().query(document, new String[]{DocumentsContract.Document.COLUMN_DISPLAY_NAME}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst() && cursor.getString(0) != null) return cursor.getString(0);
        } catch (RuntimeException ex) { /* Fall back to the provider identifier. */ }
        return "Pasta selecionada";
    }
    private void scan() {
        if (folder == null || scanning || isDestroyed()) return;
        final Uri tree = folder;
        scanning = true; choose.setEnabled(false); refresh.setEnabled(false);
        adapter.clear(); location.setText("Pasta selecionada"); status.setText("Localizando ZIPs...");
        worker.execute(() -> {
            try {
                String id = DocumentsContract.getTreeDocumentId(tree);
                String name = displayName(tree, id);
                ZipScanner.Result result = ZipScanner.scan(id, child -> children(tree, child));
                runOnUiThread(() -> {
                    if (isDestroyed() || isFinishing()) return;
                    location.setText(name);
                    adapter.addAll(result.archives);
                    status.setText(result.archives.size() + " ZIP(s) encontrado(s)." + (result.inaccessible > 0 ? " " + result.inaccessible + " pasta(s) inacessível(is)." : ""));
                    endScan();
                });
            } catch (Exception ex) {
                runOnUiThread(() -> {
                    if (isDestroyed() || isFinishing()) return;
                    status.setText("Não foi possível ler a pasta. Selecione novamente.");
                    endScan();
                });
            }
        });
    }
    private void endScan() { scanning = false; choose.setEnabled(true); refresh.setEnabled(folder != null); }

    private void updateMessage(String message) {
        android.widget.Toast.makeText(this, message, android.widget.Toast.LENGTH_LONG).show();
    }
    private void openInstaller() {
        try {
            if (Build.VERSION.SDK_INT >= 26 && !getPackageManager().canRequestPackageInstalls()) {
                startActivityForResult(new Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + getPackageName())), INSTALL_PERMISSION);
            } else AppUpdater.install(this);
        } catch (RuntimeException ex) { updateMessage("Não foi possível abrir o instalador."); }
    }
    private void checkUpdate() {
        if (!updateButton.isEnabled() || isDestroyed()) return;
        updateButton.setEnabled(false);
        updateButton.setText("Verificando e baixando...");
        updateWorker.execute(() -> {
            try {
                boolean available = AppUpdater.prepare(this);
                runOnUiThread(() -> {
                    if (isDestroyed() || isFinishing()) return;
                    resetUpdateButton();
                    if (available) openInstaller();
                    else updateMessage("Você já está na versão mais recente.");
                });
            } catch (Exception ex) {
                runOnUiThread(() -> {
                    if (isDestroyed() || isFinishing()) return;
                    resetUpdateButton();
                    updateMessage("Atualização: " + ex.getMessage());
                });
            }
        });
    }
    private void resetUpdateButton() { updateButton.setText("Atualizar aplicativo"); updateButton.setEnabled(true); }
    @Override protected void onDestroy() { worker.shutdownNow(); updateWorker.shutdownNow(); super.onDestroy(); }
}
